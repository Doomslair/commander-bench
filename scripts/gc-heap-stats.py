#!/usr/bin/env python3
"""Heap after collection from a -Xlog:gc file: median, P95 and max over all pauses, and max after a full GC (MB)."""
import re, sys
for path in sys.argv[1:]:
    after, full = [], []
    for line in open(path):
        m = re.search(r"->(\d+)M\(", line)
        if m and "Pause" in line:
            after.append(int(m.group(1)))
            if "Pause Full" in line:
                full.append(int(m.group(1)))
    after.sort()
    pct = lambda p: after[min(len(after) - 1, int(p * len(after)))]
    print(f"{path}: {len(after)} collections; heap after: median {pct(0.5)} MB, P95 {pct(0.95)} MB, max {after[-1]} MB;"
          f" after full GCs ({len(full)}): max {max(full) if full else '-'} MB")
