# Geometry

## Clipper2-java provenance

`src/main/java/com/github/micycle1/clipper2` contains Java sources from upstream tag [`2.0.1b`](https://github.com/micycle1/Clipper2-java/releases/tag/2.0.1b), commit `33f876605afc9021e11411cf1bbc17a4fccdee99`. The upstream `clipper2-2.0.1b-sources.jar` has SHA-256 `2b586573abfa0f79027d5b283fd3dadb760c6ffc0418bee60be4fc9f8da72d6a`. The Boost Software License is in `src/main/resources/META-INF/LICENSE-Clipper2-java.txt`. No native or runtime dependencies are needed. The only local change is `ClipperOffset.executeChecked`, which exposes the internal union status so a failed clip cannot be mistaken for empty erosion.

## Live offset oracle

Install `tools/oracle/requirements.txt` into a local Python virtual environment, then run:

```sh
OLC_OFFSET_ORACLE_PYTHON="$PWD/tools/.venv/bin/python" ./gradlew :core:geometry:test --rerun
```

The focused suite always runs hand-computed examples. Setting the interpreter additionally compares generated and hand-built shapes with Shapely, requiring matching topology and boundary Hausdorff distance no greater than 100 µm.

Offsets clip on a bounded sub-micrometre lattice and return whole-micrometre coordinates. Inward strips have no seam or end padding. Rounding tries one adjacent lattice point if the nearest points make a ring invalid. Results that still have collapsed or intersecting rings, or components that touch or overlap after rounding, are refused rather than silently discarded or merged. A genuine empty erosion is a successful result. Offsets are approximations, not clearance proofs.

## Exact region predicates (T-103)

Use `PolygonRegionUm.coversWithClearance(piece, guard)` for closed-set containment and minimum distance from every piece boundary to every container boundary (including hole rims). Use `overlapsInterior(other)` for positive-area intersection, including coincidence, or `isSeparatedFrom(other, gap)` for disjoint interiors and a minimum Euclidean gap. A gap of zero permits point or shared-edge contact. Equality passes at any nonnegative threshold. These are uniform distance predicates, not a placement verdict or an implementation of per-segment guard policy.

Inputs must be in the same frame and satisfy the `PolygonRegionUm` contract: simple nondegenerate outer and hole rings and pairwise disjoint holes strictly inside the outer ring. Either winding, intermediate collinear vertices, and redundant consecutive or closing vertices are safe. These functions do not validate topology and must not be used to approve unvalidated input. A negative threshold is a caller error. Every coordinate in the signed `Long` range is supported for valid input.

Proper crossings imply interior overlap and defeat containment. Otherwise vertices split each edge into open arcs whose relation to the other region is constant. Testing their exact midpoints detects strict interior/exterior arcs and, for coincident arcs, compares which side holds material. Inspecting both boundaries also detects a container hole strictly inside the piece. Once topology is established, clearance compares the squared point-to-segment minima for boundary segment pairs. `BigInteger` arithmetic handles coordinate differences, signed products and the squared rational comparison without any rounded offsets or floating-point geometry.

The focused suite always runs hand-derived cases. To run the live differential test, use a Python environment with `tools/oracle/requirements.txt` installed (including Shapely 2.2.0):

```sh
. scripts/java-home.sh
OLC_PREDICATE_ORACLE_PYTHON="/absolute/path/to/venv/bin/python" \
  ./gradlew :core:geometry:test --tests '*ExactPredicatesTest' --rerun
```

One Python process checks 10,000 seeded pairs and returns closed containment, interior overlap and both clearance decisions. The generated coordinates stay small for Shapely. Hand-derived tests cover arithmetic over the full signed `Long` range.
