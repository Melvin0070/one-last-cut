# tools

Developer-machine scripts. Nothing here ships in the app.

| Script | What it does |
|---|---|
| `check_16kb.py` | Fails if a native library in an APK is not arm64-v8a or its load segments are not 16 KB aligned. Standard library only |
| `check_module_graph.py` | Fails if a module depends on one that the system architecture graph does not allow. Standard library only |

The Python reference oracle (T-201) and the scene generator belong here too. Create `tools/.venv` for anything that needs packages; it is git-ignored.
