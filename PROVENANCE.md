# Origin of the shared implementation

The original work is copyright © 2026 Carsten Hammer. The [MIT license](LICENSE)
is unchanged. The source was maintained in two product repositories. The first
commit of this extraction imports the AFP subtree before the Maven split.

| Baseline | Git object |
| --- | --- |
| [AFP #69](https://github.com/carstenartur/afp/tree/284048e30ce73cfcfd02df32cff76237a23f9cab/document-core) | `284048e30ce73cfcfd02df32cff76237a23f9cab:document-core` |
| [JavaPostScript #255](https://github.com/carstenartur/JavaPostScript/tree/36f00c60965ec4c63b1ba4e673e87acd57c15bf2/document-core) | `36f00c60965ec4c63b1ba4e673e87acd57c15bf2:document-core` |

The AFP subtree is `68faaf3772cf6e0bf74341ea4ea50128c93b7690`. In either
checkout, run `git rev-parse COMMIT:document-core/src/main/java` using its
commit above. Both production trees are
`d786c7d18d4821f4169b421c7c10d1adad2934c9`. This is a one-time origin check.
Future contributions belong here. The products resolve a released BOM.

The API baseline in [scripts/api-embedded.txt](scripts/api-embedded.txt)
records public types and JVM signatures of the former embedded artifact.
See [MIGRATION.md](MIGRATION.md) for intentional package changes and the
new host interfaces. The consumer projects retain their own input formats,
CLI integration, browser packaging, release schedules and histories.
