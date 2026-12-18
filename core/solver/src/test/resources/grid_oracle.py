"""Stream exact-grid answers from the repository's independent desktop oracle."""
import json
from pathlib import Path
import sys

import shapely

sys.path.insert(0, str(Path.cwd()))
from tools.oracle.oracle import decide

if shapely.__version__ != "2.2.0":
    raise RuntimeError("Install the pinned tools/oracle/requirements.txt")

with Path(sys.argv[1]).open(encoding="utf-8") as cases:
    for line in cases:
        result = decide(json.loads(line))
        if result.reason is not None:
            raise RuntimeError(result.reason)
        print(result.verdict.value)
