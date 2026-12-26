#!/usr/bin/env python3
"""Judges what the attack found: exit 0 only if it ran to its end, and every finding of medium risk or higher
is in zap-accepted.json. An entry there names the rule, the method, the address (numbers as {n}), the parameter,
and why it can't harm CarePath."""
import argparse
import collections
import json
import re
import sys

# Log4Shell: it needs a server on the internet to call back to. CarePath ships only Log4j's interface, not its core.
CANNOT_RUN = {"40043"}
RISKS = ["information", "low", "medium", "high"]


def address(uri):
    path = re.sub(r"^https?://[^/]*", "", uri).split("?")[0] or "/"
    return re.sub(r"/\d+(?=/|$)", "/{n}", path)


def main():
    parser = argparse.ArgumentParser()
    for name in ("plan", "codes", "rules", "report", "accepted"):
        parser.add_argument("--" + name, required=True)
    options = parser.parse_args()
    plan, codes, rules, report, accepted = (json.load(open(path, encoding="utf-8")) for path in (
        options.plan, options.codes, options.rules, options.report, options.accepted))
    problems = ["the attack's plan: " + error for error in plan["error"]]
    if not plan["finished"]:
        problems.append("the attack didn't end in time")
    for warning in plan["warn"]:
        print("ZAP warns: " + warning)

    answers = collections.Counter()
    for site in codes.values():
        for code, count in site[0].items():
            answers[code.rsplit(".", 1)[1]] += count
    print("Requests: %d. Answers: %s" % (sum(answers.values()),
                                         ", ".join("%s: %d" % pair for pair in sorted(answers.items()))))
    for code in sorted(answers):
        # A case nobody thought of, even when no rule calls it a hole. 503 is the answer while email is off.
        if code.startswith("5") and code != "503":
            problems.append("%d requests were answered %s: see the backend's log" % (answers[code], code))

    # ZAP's list alternates: a host's name, then its rules as [name, number, quality, state, ...].
    tried = [rule["Plugin"] for host in rules["scanProgress"][1::2] for rule in host["HostProcess"]]
    print("Attack rules that ran to their end: %d of %d" % (sum(r[3] == "Complete" for r in tried), len(tried)))
    for rule in tried:
        if rule[3] != "Complete":
            print("    %s (%s): %s" % (rule[0], rule[1], rule[3]))
    cut = [rule for rule in tried if rule[3] != "Complete" and rule[1] not in CANNOT_RUN]
    if cut or not tried:
        problems.append("the attack was cut short: %d of its %d rules didn't run to their end" % (len(cut), len(tried)))

    allowed = {(a["rule"], a["method"], a["address"], a["param"]): a["reason"] for a in accepted}
    used = set()
    found = collections.OrderedDict()
    for site in report["site"]:
        for alert in site["alerts"]:
            for one in alert["instances"]:
                key = (alert["pluginid"], one["method"], address(one["uri"]), one["param"])
                found.setdefault((int(alert["riskcode"]), alert["alert"]), {}).setdefault(key, one)
    for (risk, title), places in sorted(found.items(), key=lambda f: -f[0][0]):
        print("%-11s %s (%s): %d places" % (RISKS[risk], title, next(iter(places))[0], len(places)))
        if risk < 2:
            continue
        for key, one in places.items():
            where = "%s %s, parameter \"%s\"" % key[1:]
            if key in allowed:
                used.add(key)
                print("    accepted: %s: %s" % (where, allowed[key]))
            else:
                print("    NOT ACCEPTED: %s, sent \"%s\", saw \"%s\"" % (where, one["attack"][:200], one["evidence"][:200]))
                problems.append("%s: %s" % (title, where))
    for key in allowed.keys() - used:
        print("Not found this time, though it is in the accepted list: rule %s, %s %s, \"%s\"" % key)

    for problem in problems:
        print("FAILED: " + problem, file=sys.stderr)
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
