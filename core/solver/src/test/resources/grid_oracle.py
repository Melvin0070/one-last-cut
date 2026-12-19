"""Stream exact-grid answers from the repository's independent desktop oracle."""
import json
from importlib.metadata import version
from pathlib import Path
import sys

requirements = Path("tools/oracle/requirements.txt")
for line in requirements.read_text(encoding="utf-8").splitlines():
    pin = line.split("#", 1)[0].strip()
    if pin:
        package, expected = pin.split("==")
        actual = version(package)
        if actual != expected:
            raise RuntimeError(f"Expected {pin}, found {actual}. Install {requirements}")

sys.path.insert(0, str(Path.cwd()))
from tools.oracle.oracle import decide

with Path(sys.argv[1]).open(encoding="utf-8") as cases:
    for line in cases:
        result = decide(json.loads(line))
        if result.reason is not None:
            raise RuntimeError(result.reason)
        print(result.verdict.value)
