"""Like the backend's SourceHygieneTest: no invisible or control characters in the service's own files. Tools have
turned escapes into raw characters before (byte-order mark, tab, no-break space); write them as escapes instead."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FORBIDDEN = {
    0xFEFF: "byte-order mark", 0x200B: "zero-width space", 0x200C: "zero-width non-joiner",
    0x200D: "zero-width joiner", 0x2060: "word joiner", 0x00A0: "no-break space", 0x202F: "narrow no-break space",
    **{cp: "bidi control" for cp in (0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069)},
}


def files():
    for folder in ("src", "tests", "scripts"):
        for path in (ROOT / folder).rglob("*"):
            if path.suffix in {".py", ".toml", ".json", ".md"} and path.is_file():
                yield path
    yield ROOT / "pyproject.toml"


def test_no_invisible_or_control_characters():
    problems = []
    for path in files():
        for line_no, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            for col, ch in enumerate(line, 1):
                cp = ord(ch)
                if cp in FORBIDDEN or (cp < 0x20 and ch != "\t") or cp == 0x7F:
                    problems.append(f"{path.relative_to(ROOT)}:{line_no}:{col}: U+{cp:04X} "
                                    f"{FORBIDDEN.get(cp, 'control character')}")
    assert problems == []


def test_python_files_use_spaces_not_tabs():
    tabs = [f"{p.relative_to(ROOT)}:{n}" for p in files() if p.suffix == ".py"
            for n, line in enumerate(p.read_text(encoding="utf-8").splitlines(), 1) if "\t" in line]
    assert tabs == []
