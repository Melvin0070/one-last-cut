# tools

Developer-machine scripts. Nothing here ships in the app.

| Script | What it does |
|---|---|
| `check_16kb.py` | Fails if a native library in an APK is not arm64-v8a or its load segments are not 16 KB aligned. Standard library only |
| `check_module_graph.py` | Fails if a module depends on one that the system architecture graph does not allow. Standard library only |
| `camera_handset.py` | Installs the matching CI diagnostic APKs on a selected test handset and records preview exit/pause evidence. See the [handset checklist](../docs/plans/09-handset-checks.md). Standard library only |
| `models/export_mobilesam.py` | Exports MobileSAM from source to a LiteRT encoder and box-prompted decoder, with a provenance manifest, into scratch. See [models](models/README.md). Needs the packages in `models/requirements.txt` |
| `models/make_reference.py` | Runs an exported pair on one cleared cloth crop on the laptop CPU and saves the reference tensors for the backend self-test, into scratch. See [models](models/README.md) |

See [the finite-grid reference oracle](oracle/README.md) for T-201 setup, CLI and replay instructions. The scene generator belongs here too. Create `tools/.venv` for anything that needs packages; it is git-ignored.
