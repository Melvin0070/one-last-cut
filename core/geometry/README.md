# Geometry

## Clipper2-java provenance

`src/main/java/com/github/micycle1/clipper2` contains the unmodified Java sources from upstream tag [`2.0.1b`](https://github.com/micycle1/Clipper2-java/releases/tag/2.0.1b), commit `33f876605afc9021e11411cf1bbc17a4fccdee99`. The upstream `clipper2-2.0.1b-sources.jar` has SHA-256 `2b586573abfa0f79027d5b283fd3dadb760c6ffc0418bee60be4fc9f8da72d6a`. The Boost Software License is in `src/main/resources/META-INF/LICENSE-Clipper2-java.txt`. No native or runtime dependencies are needed.

## Live offset oracle

Install `tools/oracle/requirements.txt` into a local Python virtual environment, then run:

```sh
OLC_OFFSET_ORACLE_PYTHON="$PWD/tools/.venv/bin/python" ./gradlew :core:geometry:test --rerun
```

The focused suite always runs hand-computed examples. Setting the interpreter additionally compares generated and hand-built shapes with Shapely, requiring matching topology and boundary Hausdorff distance no greater than 100 µm.
