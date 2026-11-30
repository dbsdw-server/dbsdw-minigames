#!/usr/bin/env python3
"""Links the Bazaar's Dutch/English switch to DbsdwLang (survival server 4, applied 2026-11-30).

Usage: bazaar-language-link.py <server plugins/Skript/scripts dir>
A player without a choice of their own in /shop now gets DbsdwLang's language instead of always Dutch.
Keeps a .bak-lang copy of each file (move it out of the scripts folder). Not idempotent: it stops with
MISSING when the text it expects is already changed.
"""
import shutil, sys
d = sys.argv[1]
def patch(name, reps):
    p = f"{d}/{name}"
    s = open(p, encoding="utf-8").read()
    for a, b in reps:
        if a not in s:
            sys.exit(f"MISSING in {name}: {a[:60]!r}")
        s = s.replace(a, b, 1)
    shutil.copy2(p, p + ".bak-lang")
    open(p, "w", encoding="utf-8").write(s)
    print("patched", name)

patch("bazaar_core.sk", [
('''function bzLangOf(p: offline player) :: text:
    return {bazaar::lang::%uuid of {_p}%} ? "nl"

function bzLang(p: player):
    if {bazaar::lang::%uuid of {_p}%} is "en":
        set {-bz::en} to true
    else:
        delete {-bz::en}''',
'''# Without a choice of their own (/shop taal) a player gets the language DbsdwLang detected: Dutch for
# the Netherlands, Belgium or a Dutch client, English for everyone else (or their /language choice).
function bzLangDefault(p: offline player) :: text:
    set {_l} to placeholder "dbsdwlang_lang" from {_p}
    if {_l} is "nl":
        return "nl"
    return "en"
function bzLangOf(p: offline player) :: text:
    return {bazaar::lang::%uuid of {_p}%} ? bzLangDefault({_p})

function bzLang(p: player):
    if bzLangOf({_p}) is "en":
        set {-bz::en} to true
    else:
        delete {-bz::en}'''),
('''        if {bazaar::lang::%uuid of loop-player%} is "en":
            send {_en} to loop-player''',
'''        if bzLangOf(loop-player) is "en":
            send {_en} to loop-player'''),
])
patch("bazaar_gui.sk", [
('''    if {_lang} is "en":
        set {bazaar::lang::%uuid of {_p}%} to "en"
    else:
        delete {bazaar::lang::%uuid of {_p}%}''',
'''    if {_lang} is "en":
        set {bazaar::lang::%uuid of {_p}%} to "en"
    else:
        set {bazaar::lang::%uuid of {_p}%} to "nl"'''),
])
