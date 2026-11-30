#!/usr/bin/env python3
"""Points the survival server's TAB sidebar, leaderboard holograms and MOTD at DbsdwLang's per-player texts.

Usage: survival-language-config.py <server plugins dir> [--dry-run]
Backs up each file it changes next to itself as <name>.bak-lang before writing. Idempotent: a file that
already uses the placeholders is left alone. The server must be stopped (or TAB and FancyHolograms
reloaded) for the changes to apply.
"""
import shutil
import sys
from pathlib import Path

TAB = [
    ("&#3FD8FF♛ ʀᴀɴᴋ", "%dbsdwlang_msg_tab-rank%"),
    ("&#00B84A⛃ ʙᴀ&#5BDC42ʟᴀɴ&#B6FF3Bᴄᴇ", "%dbsdwlang_msg_tab-balance%"),
    ("&#9B0000⚔ ᴋ&#CD2222ɪʟ&#FF4545ʟꜱ", "%dbsdwlang_msg_tab-kills%"),
    ("&#7B5CFF☠ ᴅᴇ&#3E97FFᴀᴛ&#00D2FFʜꜱ", "%dbsdwlang_msg_tab-deaths%"),
]
HOLO = [
    ("'&c&lMOST DEATHS &8- &c&lALL TIME'", "'%dbsdwlang_msg_holo-deaths%'"),
    ("'&a&lMOST KILLS &8- &a&lALL TIME'", "'%dbsdwlang_msg_holo-kills%'"),
    ("'&6&lRICHEST PLAYERS &8- &6&lALL TIME'", "'%dbsdwlang_msg_holo-richest%'"),
]


def patch(path: Path, pairs, dry: bool) -> int:
    if not path.exists():
        print(f"skip (missing): {path}")
        return 0
    text = path.read_text(encoding="utf-8")
    new, n = text, 0
    for old, repl in pairs:
        n += new.count(old)
        new = new.replace(old, repl)
    if n and not dry:
        shutil.copy2(path, path.with_name(path.name + ".bak-lang"))
        path.write_text(new, encoding="utf-8")
    print(f"{path.name}: {n} replacement(s){' (dry run)' if dry else ''}")
    return n


def enable_motd(path: Path, dry: bool) -> None:
    if not path.exists():
        print(f"skip (missing): {path}")
        return
    text = path.read_text(encoding="utf-8")
    if "motd:\n  enabled: true" in text:
        print("DbsdwLang config: motd already enabled")
        return
    new = text.replace("motd:\n  enabled: false", "motd:\n  enabled: true")
    if new != text and not dry:
        shutil.copy2(path, path.with_name(path.name + ".bak-lang"))
        path.write_text(new, encoding="utf-8")
    print(f"DbsdwLang config: motd.enabled -> true{' (dry run)' if dry else ''}")


def main() -> None:
    plugins = Path(sys.argv[1])
    dry = "--dry-run" in sys.argv
    patch(plugins / "TAB/config.yml", TAB, dry)
    patch(plugins / "FancyHolograms/holograms.yml", HOLO, dry)
    enable_motd(plugins / "DbsdwLang/config.yml", dry)


if __name__ == "__main__":
    main()
