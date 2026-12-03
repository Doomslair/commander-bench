#!/usr/bin/env python3
"""Generates the CardProperty.cardHasProperty part of patches/forge/0005.

cardHasProperty is one if/else-if chain of 266 branches, each testing the property string ("YouCtrl", "powerGE3", ...),
and a property that matches late in the chain (or only in the final CardState fallback) pays for up to 266 string
comparisons. It runs for every card in every "is this card valid" check, which made it the single hottest method in
profiles of slow games.

The transformation keeps the chain and every condition as they are, and puts a cheap guard in front of each:
    if (firstBranch <= k && (<original condition k>))
where firstBranch = the first branch whose condition can be true for this property string, computed once per distinct
string by evaluating the conditions' string tests in order, and cached. Conditions that also depend on something other
than the string (two of them) are treated as candidates and evaluated in the chain as before. Branches before
firstBranch can't match, so skipping them changes nothing: games replay identically (checked against recorded logs).

Usage, on Forge's original CardProperty.java (the pinned commit, before 0005):
    python3 cardproperty_dispatch.py path/to/CardProperty.java
"""
import re
import sys

path=sys.argv[1]
src=open(path).read()
def skip_str(j):
    q=src[j]; j+=1
    while src[j]!=q: j+=2 if src[j]=='\\' else 1
    return j+1
def match(i):
    d=0;j=i
    while True:
        c=src[j]
        if src.startswith('//',j): j=src.index('\n',j); continue
        if src.startswith('/*',j): j=src.index('*/',j)+2; continue
        if c in '"\'': j=skip_str(j); continue
        if c=='{': d+=1
        elif c=='}':
            d-=1
            if d==0: return j
        j+=1
def paren(i):
    d=0;j=i
    while True:
        c=src[j]
        if c in '"\'': j=skip_str(j); continue
        if c=='(':d+=1
        elif c==')':
            d-=1
            if d==0:return j
        j+=1
WS=re.compile(r'(?:\s|//[^\n]*\n|/\*.*?\*/)*else\s+if\s*',re.S)
j=src.index('if (property.equals("noName"))')
chain_start=j
spans=[]  # (cond_open_paren, cond_close_paren)
k=paren(j+3); spans.append((j+3,k)); b=src.index('{',k); j=match(b)+1
while True:
    m=WS.match(src,j)
    if not m: break
    p=m.end(); k=paren(p); spans.append((p,k)); b=src.index('{',k); j=match(b)+1
conds=[src[a+1:b] for a,b in spans]
n=len(conds)
PURE=re.compile(r'property\.(equals|startsWith|endsWith|contains|equalsIgnoreCase)\("(?:[^"\\]|\\.)*"\)|\|\||&&|!|\(|\)|\s')
def pure_part(c):
    c1=' '.join(c.split())
    if not PURE.sub('',c1): return c1
    if c1=='property.equals("CanBeSacrificedBy") && spellAbility instanceof SpellAbility': return 'property.equals("CanBeSacrificedBy")'
    return None  # runtime-only: always a candidate
# rewrite conditions from the back so offsets stay valid
out=src
for idx in range(n-1,-1,-1):
    a,b=spans[idx]
    out=out[:a+1]+'firstBranch <= %d && (%s)'%(idx+1,conds[idx])+out[b:]
# insert lookup right before chain
lookup='final int firstBranch = firstBranch(property);\n        '
out=out[:chain_start]+lookup+out[chain_start:]
# add helper methods before the method's class end: put after cardHasProperty method -> simplest: before 'private static boolean hasTimestampMatch'
fb=['    /** Index (1-based) of the first branch of cardHasProperty\'s chain that can match this property; earlier branches are skipped. */',
    '    private static int firstBranchUncached(final String property) {']
for idx,c in enumerate(conds):
    p=pure_part(c)
    if p is None:
        fb.append('        return %d; // decided at run time'%(idx+1)); break
    fb.append('        if (%s) return %d;'%(p,idx+1))
else:
    fb.append('        return %d;'%(n+1))
fb.append('    }')
fb.append('')
fb.append('    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> FIRST_BRANCH = new java.util.concurrent.ConcurrentHashMap<>();')
fb.append('')
fb.append('    private static int firstBranch(final String property) {')
fb.append('        final Integer cached = FIRST_BRANCH.get(property);')
fb.append('        if (cached != null) {')
fb.append('            return cached;')
fb.append('        }')
fb.append('        final int first = firstBranchUncached(property);')
fb.append('        if (FIRST_BRANCH.size() < 100_000) {')
fb.append('            FIRST_BRANCH.put(property, first);')
fb.append('        }')
fb.append('        return first;')
fb.append('    }')
fb.append('')
anchor='    private static boolean hasTimestampMatch('
assert out.count(anchor)==1
out=out.replace(anchor,'\n'.join(fb)+'\n'+anchor)
open(path,'w').write(out)
print('branches',n)
