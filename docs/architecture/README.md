# C4 diagrams for muzlib-android

The first three C4 levels, written as [C4-PlantUML](https://github.com/plantuml-stdlib/C4-PlantUML)
sources. The `.png` and `.svg` files are rendered from them.

| Level | Source | Image |
|---|---|---|
| 1. System Context | [c4-context.puml](c4-context.puml) | [png](c4-context.png) · [svg](c4-context.svg) |
| 2. Container | [c4-container.puml](c4-container.puml) | [png](c4-container.png) · [svg](c4-container.svg) |
| 3. Component (Android app) | [c4-component.puml](c4-component.puml) | [png](c4-component.png) · [svg](c4-component.svg) |

Render after editing (PlantUML includes the C4 library; `smetana` layout, so Graphviz isn't needed):

```bash
java -jar plantuml.jar -tpng c4-context.puml c4-container.puml c4-component.puml
java -jar plantuml.jar -tsvg c4-context.puml c4-container.puml c4-component.puml
```

## Modelling decisions

- **No backend.** The whole system runs on the phone, so the context has only the user,
  public services (YouTube Music, its media servers, lyrics services) and other parts of the
  phone (other apps; the Android system, which runs and restarts background work and shows
  notifications and media controls).
- **YouTube is split in two.** The InnerTube API (search, pages, lyrics, sign-in) and the
  media servers (audio, covers) are used by different containers in different ways: the
  engine talks to both, the playback service only to the media servers.
- **What counts as a container on one phone.** C4 containers are separately running units.
  Here they are: the Java app, the playback service (its own foreground lifecycle), the
  embedded Python runtime (a different language runtime, reached only through Chaquopy),
  the native tools yt-dlp starts as processes (FFmpeg, QuickJS), and two data stores.
  They are all shipped in one APK, which is why they share one system boundary.
- **The port is at the Java–Python edge.** The arrow between the Android app and the engine
  is the `MusicDownloader` port with the Chaquopy adapter.
- **Components are ports and adapters.** The Component diagram opens up the Android app:
  the UI layer, the plain-Java core with its three ports (`MusicDownloader`, `QueueStore`,
  `TrackDestination`), the adapters that implement them or drive the core
  (`ChaquopyMuzlibAdapter`, `JsonQueueStore`, `SafTrackDestination`, `DownloadWorker`), and
  `MuzlibApplication`, the composition root, which is the only place that wires an adapter
  to a port. `ArchitectureTest` checks these dependency rules on every build.

## Differences from the topic plan

- WorkManager **supervises** downloads instead of running each one: a foreground
  `DownloadWorker` keeps the process alive while the core `DownloadQueue` has work, and the
  queue is saved so a restarted worker can pick it up. The downloads themselves stay on the
  engine's single Python thread. See [../week3-background-downloads.md](../week3-background-downloads.md).
- Streaming (the playback service) was added beyond the original plan.
