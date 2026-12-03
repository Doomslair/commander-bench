#!/usr/bin/env python3
"""Rewrites Forge's static-ability query loops to skip modes the game has never seen (part of patch 0006).

A rules query such as "does any static ability make this creature assign combat damage by toughness?" scans every
static ability of every card in the static-ability zones:

    for (final Card ca : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
        for (final StaticAbility stAb : ca.getStaticAbilities()) {
            if (!stAb.checkConditions(StaticAbilityMode.CombatDamageToughness)) {
                continue;
            }
            ...

This script changes the outer loop's collection to game.getStaticAbilitySourcesFor(StaticAbilityMode.X), which is the
same cards, or no cards when no card of the game has ever had a static ability with mode X (Game.mayHaveStaticAbility).
A filter that accepts either of two modes (checkMode(A) || checkMode(B)) becomes getStaticAbilitySourcesFor(A, B); a mode
held in a variable is passed as that variable, if the loop doesn't assign it.
With no cards the loop does nothing, which is what it would have done anyway: every ability it looked at would have
been skipped by the first statement. So a loop is only rewritten when
  - the outer loop's body is nothing but the inner loop,
  - the inner loop walks <outer variable>.getStaticAbilities(),
  - the inner loop's first statement skips (continue) every ability for which checkConditions(X) or checkMode(X) is
    false (or both checkMode(A) and checkMode(B)),
  - and the collection is taken from a Game (a variable declared as Game, or a getGame() call).
Every other loop is left as it is and listed.

usage: static_mode_sources.py FORGE_DIR [--check]   (--check: report only, change nothing)
"""
import os
import re
import sys

OUTER = re.compile(
    r'for \(final Card (\w+) : ((?:[\w.]+\.)?getGame\(\)|\w+)\.getCardsIn\(ZoneType\.STATIC_ABILITIES_SOURCE_ZONES\)\) \{')
INNER = re.compile(r'\s*for \(final StaticAbility (\w+) : (\w+)\.getStaticAbilities\(\)\) \{')
MODE = r'(StaticAbilityMode\.\w+|\w+)'
CONTINUE = r'(?:\{\s*continue;\s*\}|continue;)'
# "if (!stAb.checkConditions(M)) continue;" or "if (!(stAb.checkMode(A) || stAb.checkMode(B))) continue;"
SKIP = re.compile(r'\s*if \(!(\w+)\.(?:checkConditions|checkMode)\(' + MODE + r'\)\) ' + CONTINUE)
SKIP_ANY = re.compile(r'\s*if \(!\((\w+)\.checkMode\(' + MODE + r'\) \|\| (\w+)\.checkMode\(' + MODE + r'\)\)\) ' + CONTINUE)


def skip_modes(src, at, ability):
    """The modes an ability needs to get past the inner loop's first statement, or None if it is not such a filter."""
    m = SKIP.match(src, at)
    if m and m.group(1) == ability:
        return [m.group(2)]
    m = SKIP_ANY.match(src, at)
    if m and m.group(1) == ability and m.group(3) == ability:
        return [m.group(2), m.group(4)]
    return None


def block_end(src, open_brace):
    """Index just past the brace matching the one at open_brace (Java source here has no braces in strings)."""
    depth = 0
    i = open_brace
    while i < len(src):
        c = src[i]
        if c == '{':
            depth += 1
        elif c == '}':
            depth -= 1
            if depth == 0:
                return i + 1
        elif src.startswith('//', i):
            i = src.index('\n', i)
            continue
        elif src.startswith('/*', i):
            i = src.index('*/', i) + 2
            continue
        i += 1
    raise ValueError('unbalanced braces')


def rewrite(src, path):
    out = []
    done, skipped = [], []
    pos = 0
    for m in OUTER.finditer(src):
        var, recv = m.group(1), m.group(2)
        line = src.count('\n', 0, m.start()) + 1
        body_start = m.end()
        body_end = block_end(src, m.end() - 1) - 1  # index of the outer loop's closing brace
        inner = INNER.match(src, body_start)
        why = None
        if recv != 'game' and not recv.endswith('getGame()'):
            why = 'collection is not taken from a Game'
        elif recv == 'game' and not re.search(r'\bGame game\b', src):
            why = '"game" is not declared as a Game'
        elif not inner or inner.group(2) != var:
            why = 'outer loop body does not start with a loop over its getStaticAbilities()'
        else:
            inner_end = block_end(src, inner.end() - 1)
            if src[inner_end:body_end].strip():
                why = 'outer loop body has more than the inner loop'
            else:
                modes = skip_modes(src, inner.end(), inner.group(1))
                if not modes:
                    why = 'inner loop does not start by skipping abilities without one mode'
                else:
                    for md in modes:
                        # a mode held in a variable must not change while the loop runs
                        if not md.startswith('StaticAbilityMode.') and re.search(r'\b' + md + r'\s*=[^=]', src[body_start:body_end]):
                            why = f'mode variable {md} is assigned inside the loop'
        if why:
            skipped.append(f'{path}:{line}: {why}')
            continue
        modes = skip_modes(src, inner.end(), inner.group(1))
        out.append(src[pos:m.start()])
        out.append(f'for (final Card {var} : {recv}.getStaticAbilitySourcesFor({", ".join(modes)})) {{')
        pos = m.end()
        done.append(f'{path}:{line}: {", ".join(modes)}')
    out.append(src[pos:])
    return ''.join(out), done, skipped


def main():
    forge = sys.argv[1]
    check = '--check' in sys.argv
    roots = [os.path.join(forge, d, 'src/main/java') for d in ('forge-game', 'forge-ai')]
    all_done, all_skipped = [], []
    for root in roots:
        for dirpath, _, files in os.walk(root):
            for f in sorted(files):
                if not f.endswith('.java'):
                    continue
                path = os.path.join(dirpath, f)
                src = open(path, encoding='utf-8').read()
                if 'STATIC_ABILITIES_SOURCE_ZONES' not in src:
                    continue
                new, done, skipped = rewrite(src, os.path.relpath(path, forge))
                all_done += done
                all_skipped += skipped
                if done and not check:
                    if 'import forge.game.staticability.StaticAbilityMode;' not in new and 'package forge.game.staticability;' not in new:
                        new = new.replace('\nimport ', '\nimport forge.game.staticability.StaticAbilityMode;\nimport ', 1)
                    # the rewritten loop may have been the file's only use of ZoneType (Forge's checkstyle rejects unused imports)
                    imp = 'import forge.game.zone.ZoneType;\n'
                    if imp in new and not re.search(r'\bZoneType\b', new.replace(imp, '')):
                        new = new.replace(imp, '')
                    open(path, 'w', encoding='utf-8').write(new)
    print(f'rewritten: {len(all_done)}')
    for d in all_done:
        print('  ' + d)
    print(f'left as they are: {len(all_skipped)}')
    for s in all_skipped:
        print('  ' + s)


if __name__ == '__main__':
    main()
