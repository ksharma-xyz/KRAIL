#!/usr/bin/env python3
"""
Asks the live NSW departures API about every train, metro, light rail and ferry stop the app bundles.

The bundled stops come from the NSW GTFS feed; the departure board asks a different NSW API. When the
two disagree about a stop's id, the board opens empty and nothing in a unit test can see it. In June
2026 West Ryde Station was bundled as 211425, a bus stop with the same name, and stayed that way for
months. This check fails on that.

A stop FAILS when
  - it has no departures and the API does not know the id as a stop of its own, or
  - it is a train, metro or light rail stop and the API says the id belongs to another stop. The id is
    then one part of that stop, so the board shows buses without the trains, or trams one way only.
A ferry wharf may have an id inside a bigger stop: every ferry there still leaves from it.
A stop with no departures whose id is right (a closed line, a wharf out of season) is only a warning.

Bus stops are left out. One in five has no departures on a school holiday with a perfectly good id, so
the API's answer says nothing about the id.

Usage, from the project root:
    python3 scripts/check_station_ids.py                  # the release check, about three minutes
    python3 scripts/check_station_ids.py --write-ledger   # after a pass, rewrite config/station-ids.txt

Needs ANDROID_NSW_TRANSPORT_API_KEY in the environment or local.properties. No pip dependencies.
Exit codes: 0 pass, 1 a stop is wrong, 2 the check could not be completed.
"""

import argparse
import gzip
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request

from extract_nsw_stops import PB_PATH, _read_ld, _read_varint, _skip_field

LEDGER_PATH = "config/station-ids.txt"
EXCEPTIONS_PATH = "config/station-id-exceptions.txt"
KEY_NAME = "ANDROID_NSW_TRANSPORT_API_KEY"
URL = (
    "https://api.transport.nsw.gov.au/v1/tp/departure_mon?outputFormat=rapidJSON"
    "&coordOutputFormat=EPSG:4326&mode=direct&type_dm=stop&name_dm={}"
    "&departureMonitorMacro=true&TfNSWDM=true"
)
TRAIN, METRO, LIGHT_RAIL, FERRY = 1, 2, 4, 9
CHECKED_MODES = {TRAIN, METRO, LIGHT_RAIL, FERRY}
RAIL_MODES = {TRAIN, METRO, LIGHT_RAIL}
SECONDS_BETWEEN_CALLS = 0.25  # the NSW key allows five a second
ATTEMPTS = 4
MAX_UNANSWERED = 5
LEDGER_HEADER = """\
# Every train, metro, light rail and ferry stop the app bundles: stopId|stopName.
# StationLedgerTest fails when a stops data update drops, renames or changes the id of one of these.
# Do not edit by hand: python3 scripts/check_station_ids.py --write-ledger
"""


def read_parent_stops(path):
    """The bundled parent stops as (id, name, modes). An absent isParent flag means parent."""
    with open(path, "rb") as f:
        data = f.read()
    stops, pos = [], 0
    while pos < len(data):
        _, pos = _read_varint(data, pos)
        raw, pos = _read_ld(data, pos)
        stop = _read_stop(raw)
        if stop is not None:
            stops.append(stop)
    return stops


def _read_stop(raw):
    stop_id, name, modes, is_parent, pos = "", "", set(), True, 0
    while pos < len(raw):
        tag, pos = _read_varint(raw, pos)
        field, wire = tag >> 3, tag & 7
        if field == 1:
            value, pos = _read_ld(raw, pos)
            stop_id = value.decode()
        elif field == 2:
            value, pos = _read_ld(raw, pos)
            name = value.decode()
        elif field == 5 and wire == 2:
            value, pos = _read_ld(raw, pos)
            modes |= set(value)  # product classes are all below 128, so one byte each
        elif field == 5:
            value, pos = _read_varint(raw, pos)
            modes.add(value)
        elif field == 6:
            value, pos = _read_varint(raw, pos)
            is_parent = bool(value)
        else:
            pos = _skip_field(raw, pos, wire)
    return (stop_id, name, modes) if is_parent else None


def read_exceptions():
    exceptions = {}
    with open(EXCEPTIONS_PATH, encoding="utf-8") as f:
        for line in f:
            entry, _, reason = line.partition("#")
            if entry.strip():
                if not reason.strip():
                    sys.exit(f"{EXCEPTIONS_PATH}: {entry.strip()} has no reason")
                exceptions[entry.strip()] = reason.strip()
    return exceptions


def api_key():
    key = os.environ.get(KEY_NAME)
    if not key and os.path.exists("local.properties"):
        with open("local.properties", encoding="utf-8") as f:
            match = re.search(rf'^{KEY_NAME}\s*=\s*"?([^"\n]+)', f.read(), re.M)
            key = match.group(1).strip() if match else None
    if not key:
        print(f"{KEY_NAME} is not set", file=sys.stderr)
        sys.exit(2)
    return key


def ask(stop_id, key):
    """(departure count, ids the API resolved the stop to), or None when it would not answer."""
    request = urllib.request.Request(
        URL.format(stop_id),
        headers={
            "Authorization": f"apikey {key}",
            "Accept-Encoding": "gzip",
            "User-Agent": "KRAIL-station-check/1.0 (https://github.com/ksharma-xyz/KRAIL)",
        },
    )
    for attempt in range(ATTEMPTS):
        time.sleep(SECONDS_BETWEEN_CALLS if attempt == 0 else 5 * attempt)
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                body = response.read()
                if response.headers.get("Content-Encoding") == "gzip":
                    body = gzip.decompress(body)
            reply = json.loads(body)
            return len(reply.get("stopEvents") or []), [x.get("id") for x in reply.get("locations") or []]
        except (urllib.error.URLError, TimeoutError, ConnectionError, ValueError):
            continue
    return None


def judge(stop_id, modes, departures, resolved):
    """('fail' | 'warn' | 'ok', why). Pure, so --self-test can hold it to the real cases."""
    own_stop = resolved == [stop_id]
    belongs_to = ", ".join(x or "?" for x in resolved) or "nothing"
    if departures == 0 and not own_stop:
        return "fail", f"no departures, and the API resolves it to {belongs_to}"
    if modes & RAIL_MODES and not own_stop:
        return "fail", f"the API says this id belongs to {belongs_to}"
    if departures == 0:
        return "warn", "right id, but no departures right now"
    return "ok", ""


def self_test():
    cases = [
        ("West Ryde shipped as its bus stop", ("211425", {1, 5}, 0, ["211420"]), "fail"),
        ("Gerringong shipped as its bus stop, buses only", ("253476", {1, 5}, 31, ["253420"]), "fail"),
        ("West Ryde", ("211420", {1, 5}, 40, ["211420"]), "ok"),
        ("an id the API has never heard of", ("1", {9}, 0, []), "fail"),
        ("Glebe Light Rail shipped as one platform", ("203781", {4}, 40, ["203755"]), "fail"),
        ("Glebe Light Rail", ("203755", {4}, 40, ["203755"]), "ok"),
        ("a wharf inside a bigger stop", ("20883", {9}, 34, ["208899"]), "ok"),
        ("a station with no trains tonight", ("200060", {1}, 0, ["200060"]), "warn"),
    ]
    wrong = [name for name, args, expected in cases if judge(*args)[0] != expected]
    for name in wrong:
        print(f"SELF TEST FAILED: {name}")
    return not wrong


def write_ledger(stops):
    with open(LEDGER_PATH, "w", encoding="utf-8") as f:
        f.write(LEDGER_HEADER)
        f.writelines(f"{stop_id}|{name}\n" for stop_id, name, _ in sorted(stops, key=lambda s: (s[1], s[0])))
    print(f"Wrote {len(stops)} stops to {LEDGER_PATH}")


def main():
    parser = argparse.ArgumentParser(description="Check bundled stop ids against the live NSW API")
    parser.add_argument("--write-ledger", action="store_true")
    parser.add_argument("--self-test", action="store_true", help="check the rules only, no network")
    args = parser.parse_args()

    if not self_test():
        return 1
    if args.self_test:
        print("Self test passed")
        return 0

    key = api_key()
    exceptions = read_exceptions()
    stops = [s for s in read_parent_stops(PB_PATH) if s[2] & CHECKED_MODES]
    if len(stops) < 400:
        print(f"Only {len(stops)} stops found in {PB_PATH}, so the file or this reader is broken")
        return 2

    failed, warned, excused, unanswered = [], [], set(), []
    for stop_id, name, modes in stops:
        answer = ask(stop_id, key)
        if answer is None:
            unanswered.append(f"  {stop_id} {name}")
            if len(unanswered) > MAX_UNANSWERED:
                print("The NSW API is not answering, so the stops could not be checked")
                return 2
            continue
        verdict, why = judge(stop_id, modes, *answer)
        if verdict == "fail" and stop_id in exceptions:
            excused.add(stop_id)
        elif verdict == "fail":
            failed.append(f"  {stop_id} {name}: {why}")
        elif verdict == "warn":
            warned.append(f"  {stop_id} {name}: {why}")

    print(f"Checked {len(stops)} stops: {len(failed)} wrong, {len(warned)} quiet, {len(excused)} known exceptions")
    for title, lines in (("WRONG", failed), ("Quiet", warned), ("No answer", unanswered)):
        if lines:
            print(f"\n{title}\n" + "\n".join(lines))
    no_longer_needed = sorted(set(exceptions) - excused)
    if no_longer_needed:
        print(f"\nIn {EXCEPTIONS_PATH} but fine or gone now, consider removing: {', '.join(no_longer_needed)}")
    if failed:
        print("\nThese boards open empty or with departures missing. Fix the stop in KRAIL-GTFS, not here.")
        return 1
    if unanswered:
        print("\nSome stops were not checked. Run it again.")
        return 2
    if args.write_ledger:
        write_ledger([s for s in stops if s[0] not in exceptions])
    return 0


if __name__ == "__main__":
    sys.exit(main())
