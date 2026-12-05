#!/usr/bin/env python3
"""Write a tournament/probe config whose entrants are decklist files ("kind": "list").

    scripts/deck-config.py decks/custom/*.txt > bench/competency-workloads/custom.json

Settings other than the entrants are copied from bench/competency-workloads/config.json.
"""
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def main(paths):
    with open(os.path.join(ROOT, "bench", "competency-workloads", "config.json")) as f:
        cfg = json.load(f)
    cfg["entrants"] = []
    for p in paths:
        with open(p, encoding="utf-8") as f:
            text = f.read()
        cfg["entrants"].append({"name": os.path.splitext(os.path.basename(p))[0], "kind": "list", "list": text})
    json.dump(cfg, sys.stdout, indent=1)
    sys.stdout.write("\n")


if __name__ == "__main__":
    main(sys.argv[1:])
