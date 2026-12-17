# testdata

| Folder | Holds | Written by |
|---|---|---|
| `fakes/` | One invented order as JSON, read by the fakes in `core:model`'s test fixtures. Plausible shapes, **not** expected answers | Hand; `SerialisationTest` fails when it no longer matches the types |
| `paper/` | The paper answer key as data | T-803 |
| `scenes/` | Scene generator settings and golden outputs | Script, never by hand |
| `protocol/` | Steel-rule protocol sheets as CSV | People |
| `field/` | Filled sheets, stills, anonymised interview notes | People |

No real customer data goes in any of them.
