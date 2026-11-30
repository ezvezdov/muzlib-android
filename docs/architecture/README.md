# C4 diagrams for muzlib-android

Drafts of the first two C4 levels, written as [C4-PlantUML](https://github.com/plantuml-stdlib/C4-PlantUML)
sources. The `.png` and `.svg` files are rendered from them.

| Level | Source | Image |
|---|---|---|
| 1. System Context | [c4-context.puml](c4-context.puml) | [png](c4-context.png) · [svg](c4-context.svg) |
| 2. Container | [c4-container.puml](c4-container.puml) | [png](c4-container.png) · [svg](c4-container.svg) |

Render after editing (PlantUML includes the C4 library; `smetana` layout, so Graphviz isn't needed):

```bash
java -jar plantuml.jar -tpng -tsvg c4-context.puml c4-container.puml
```

## Modelling decisions

- **No backend.** The whole system runs on the phone, so the context has only the user,
  public services (YouTube Music, its media servers, lyrics services) and other parts of the
  phone (other apps, the system media controls).
- **YouTube is split in two.** The InnerTube API (search, pages, lyrics, sign-in) and the
  media servers (audio, covers) are used by different containers in different ways: the
  engine talks to both, the playback service only to the media servers.
- **What counts as a container on one phone.** C4 containers are separately running units.
  Here they are: the Java app, the playback service (its own foreground lifecycle), the
  embedded Python runtime (a different language runtime, reached only through Chaquopy),
  the native tools yt-dlp starts as processes (FFmpeg, QuickJS), and two data stores.
  They are all shipped in one APK, which is why they share one system boundary.
- **The port is at the Java–Python edge.** The arrow between the Android app and the engine
  is the `MusicDownloader` port with the Chaquopy adapter; the Component diagram (level 3)
  will open up the Android app to show the core, the adapter and the UI.

## Differences from the topic plan

- Downloads don't use `WorkManager`: they run on a thread inside the Python engine, with
  progress reported back through callbacks, and the queue lives in the Java core.
- Streaming (the playback service) was added beyond the original plan.
