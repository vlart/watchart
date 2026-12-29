# Watchart for Android TV

![Watchart banner](app/src/main/res/drawable-xhdpi/banner.png)

Watchart is a movie and TV series browser for home use, built with Kotlin and Jetpack Compose for TV. It requires Android TV or Google TV running Android 6.0 or later, with a system WebView. [Version 1.0 home screen on an emulator](docs/home.png).

After you select Watch, Watchart shows a loading screen with the movie or series title while its built-in browser loads the page. It checks for a saved position in supported players, then sends the F key to the player to request full screen and retries once if needed. The loading screen fades out when the player enters full screen. Trailers open in the regular browser view.

If the page does not respond or the player has not entered full screen after 15 seconds, choose Retry, Show page, or Back. In the manual browser view, you can use the Full screen button, the player's own full-screen control, or an external browser. Watchart does not modify the site's content.

Version 1.1 updated the [icon](docs/watchart-icon.png), [TV banner](docs/watchart-banner.png), and header logo. If you already have Watchart 1.0 from this project, install the new APK as an update. You do not need to uninstall the existing app. To regenerate only the logo and banner, run `java art/Artwork.java brand` from the project root.

## Catalog and episode previews

With a TMDB key configured in Settings, both Watchart and Lab use TMDB for search, title details and episode previews. Open Seasons and move between episodes to see the still, title, runtime, rating and synopsis when available. Watchart fetches metadata once per season while the screen stays open. Selecting an episode starts playback.

Both builds include a [Wikidata ID index](docs/009-wikidata.md). Each app installs its own private SQLite copy on first lookup. Watchart checks saved matches and this index before using a PoiskKino search at playback time. Some titles lack a reliable match. The optional scheduled ADB update targets Lab only.

## Local configuration

To build from source, copy the [configuration template](.env.example) to `.env` in the project root if the file does not already exist. Fill in your own addresses before building. Use UTF-8 and one `NAME=value` entry per line, without quotes or spaces around the equals sign. Environment variables take precedence over `.env`. Gradle uses `.env.example` for any remaining values.

```sh
test -e .env || cp .env.example .env
```

| Variable | Purpose |
| --- | --- |
| `WATCHART_SEARCH_URL` | HTTPS search URL template with one `{query}` placeholder. The app encodes the query as UTF-8. |
| `WATCHART_SEASONS_URL` | HTTPS season list template on the catalog host with an `{id}` placeholder. Return movieId, number and episodesCount in docs. |
| `WATCHART_DETAILS_URL` | HTTPS title details URL template with an `{id}` placeholder. |
| `WATCHART_FILM_URL`, `WATCHART_SERIES_URL` | Separate HTTPS viewing page templates with an `{id}` placeholder. |
| `WATCHART_ALTERNATE_VIEWER_ORIGIN` | Optional second exact HTTPS origin when the viewer redirects to a different trusted domain. The embedded player origin must still match. |
| `WATCHART_VIEWER_ORIGIN`, `WATCHART_PLAYER_ORIGIN` | Exact HTTPS origins of the final viewing page after redirects and the embedded player. Enter the scheme and host, with a port only if needed. Omit trailing slashes, paths and wildcards. Both values are required for the WatchArt panel, watch history and resume. The APK supplies an initial player origin. Watchart detects changes automatically. |
| `WATCHART_CATALOG_SITE`, `WATCHART_KEY_BOT` | Optional catalog website address and bot name, including `@`, for the settings screen. |
| `WATCHART_TV`, `WATCHART_APK_SHA256` | Used only by the local [key transfer utility](tools/tv-key/README.md). |

During playback setup, a passive script looks for a supported video and seek bar in a single large, visible direct iframe of the configured viewer. The reported HTTPS origin must match the frame source. Watchart can reopen the page once to attach the playback bridge to that exact origin. The bridge is never registered with a wildcard. This checks compatibility, not domain ownership.

The TV remembers up to eight player origins that passed the fullscreen and controls check (including the native panel when enabled). It starts with the last successful origin. An unsuccessful new origin is skipped for 15 minutes. Discovery never probes saved hosts in the background.

Without `.env`, the app and local tests build using reserved `.invalid` domains. Replace all four URL templates for actual search and viewing. Use only catalog addresses you trust, since the app sends your API key to those addresses. Put placeholders in the URL path or query string. Rebuild the APK after changing Android app settings.

## Installing on a TCL TV

1. Copy the locally built `app/build/outputs/apk/debug/app-debug.apk` to a USB drive and open it with the TV's file manager. If prompted, allow installation from that source. You can revoke the permission after installing.
2. If the TV is already connected to your computer through ADB, run `adb install -r app/build/outputs/apk/debug/app-debug.apk` instead.
3. Open **Watchart** from the app list. Obtain your own API key from the catalog provider. Open the settings icon at the top right, or start your first search. Select the API key field, press OK, enter the key, and select Save. You can also replace or delete the key there.

The [example settings file without a secret](docs/catalog.example.xml) shows the local storage format. You do not need to edit files or rebuild the APK to enter a key. A key bundled in an APK can be extracted, so this build does not include one. The key is stored in the TV's private SharedPreferences without additional encryption. Backups are disabled. Anyone with debugging or root access could read the key. Turn off ADB when you no longer need it. The app does not log the key and sends it only to the catalog in the `X-API-KEY` header.

## Search and remote control checks

The app currently displays Russian labels. In the instructions below, Search means «Найти», Watch means «Смотреть», Retry means «Повторить», Show page means «Показать страницу», and Save means «Сохранить».

- Press OK on the search field, enter a title, and select Search. Check microphone input and voice input cancellation. Voice search requires a system service that recognizes Russian speech.
- Use the arrow keys to select a movie, then a series. Check the poster, description, rating, genres, and trailer when available. Up and Down scroll long descriptions. Back returns to the selected poster.
- Select Watch. For a movie with ID 507, confirm that 507 replaces `{id}` in `WATCHART_FILM_URL`. Series use `WATCHART_SERIES_URL`. The app blocks navigation when the type is unknown or the ID is invalid. It displays the external site's response as received, including HTTP 404 pages.
- Full screen opens with no Watchart selection. Press OK to play or pause. Up and Down request the player controls without pausing.

| Remote | Action |
| --- | --- |
| Right, then OK when a skip or next episode prompt appears | With no selection, press Right to highlight the prompt and OK to activate it. Left cancels. You can also reach it with Left from Play. Without a prompt, Right keeps its normal playback behavior. |
| Up | Select the top row. Movies may have an audio menu. Series can have season, episode and audio menus. |
| Left / Right | Move between menus or controls in the selected row. |
| OK on a menu | Open the list. Use Up and Down to choose an item, then OK to confirm and return to the same menu. |
| Down from the top row or from playback | Focus Play/Pause in the bottom row. Use Left and Right to reach the timeline and other controls. |
| OK on the timeline | Enter seek mode. Left and Right ask the player to seek. OK returns to the bottom row. |
| Back | Cancel an open list or dismiss player settings. Otherwise return directly to the title details, including during loading. |

To check selection and cancellation, choose a different season and wait for the new episode list to load. The mint outline should remain on Season throughout loading, with no blue flash on Play. Watchart keeps keyboard focus on the native menu while the source changes and hands it back when the next command needs the web player. Press Right to select Episode. In long lists, navigation starts on the first item below the search box. Confirm an episode and repeat the check with a different audio track. Try pressing OK and Back in quick succession as well as pressing Back after the list is fully visible. The first Back should leave the previous choice intact and keep the player open. The next Back should return to the details.

During playback, Watchart clears its selection and hints after four seconds of inactivity. The timer is suspended while paused or choosing from a list. In **Settings** («Настройки»), toggle **Show hints** («Показывать подсказки») and select **Save**. The switch defaults to on and is stored separately from the API key. It controls Watchart's hints, including the loading screen tips. The external player handles its own tooltips and panel animations.

Watchart sends pointer and keyboard events to the built-in browser. On Android 8 and newer, it samples a horizontal line or a small area above the timeline in its own window to locate controls. Samples stay in memory and are discarded immediately. Older devices use fixed positions. Control placement and shortcuts depend on the player layout tested on TCL. Check the outline before pressing OK if the layout changes.

- In the manual browser view, Left and Right move between available elements, OK activates them, and Up and Down scroll the page. At the top of the page, press Up or Menu to reach the browser toolbar. Supported controls depend on the site's player.

## Watch history and resume

Select **History** («История») above the search field to see completed and unfinished titles, newest first. Each movie and each episode has its own row. Press OK to open title details. Hold OK for one second to open the removal dialog for the selected episode or movie. Select Delete to confirm or press Back to cancel.

In both History and Continue watching, the hold indicator starts after 150 ms and fills at one second. **Показывать подсказки** controls the on-screen instructions.

Hold OK for one second on a **Continue watching** card or use the trash icon in title details. Choose **Убрать** to hide the movie or series from the home row and TV preview channel. History, episode marks and playback positions stay intact. New playback progress brings an unfinished title back.

In series details, select **Seasons** («Сезоны»). Move left or right between tabs and down to browse episodes. Unplayed episodes have no icon. A half-filled circle indicates partial progress and a checkmark indicates completion. Press OK to request the selected season and episode. Watchart checks the season and episode before recording progress. Fullscreen can open while verification is pending. Check the player labels before pressing Play.

Use the eye in title details to mark a movie or an entire series as watched. This hides it from Continue watching. Select the eye again to restore your saved progress. New playback clears the manual mark.

Watchart keeps a separate progress record for each observed season and episode. Older history contributes only the last known episode. An unmarked episode has no confirmed completion in Watchart. The episode list uses the catalog's season counts and falls back to saved entries offline. Rewatching an episode retains its watched checkmark. Completion means the player reported the end or playback reached 98% of a video lasting at least five minutes. A finished episode stays in **Continue watching** when the player reports a next episode.

**Save history** («Сохранять историю») defaults to on. Turn it off and select Save to pause recording and withdraw cards from Continue watching and the launcher. Saved entries remain in History until removed. Turning recording back on restores unfinished entries. Clear history requires confirmation and also removes the published cards.

On Android TV 8+ the app shares unfinished titles with the system TV provider in a Watchart preview channel. Launchers such as Google TV and Orbit Home control how many cards they show. This can expose titles, artwork and progress to other TV users and apps with TV listings access. Selecting a card requests resume from the player. Orbit Home 0.1.4 supports the full Watchart row in recent-first order.

The **Resume playback** switch («Продолжать с места остановки») is on by default. Turn it off and save to open titles without automatically accepting a bookmark. You can still use **Continue** on a saved title. Remove individual records in History or confirm «Очистить историю» in Settings to clear them all. This leaves the provider's separate bookmarks and API key intact.

Watchart stores one entry per catalog ID in private app preferences. It updates progress about every five seconds during playback and saves the latest observation when you pause, leave the player or put the app in the background. Power loss may cost the last few seconds. The local history starts when you watch through version 1.8. A previous bookmark can still work if the player offers it.

The bundled WebKit observer runs only on the configured player origin. It reads the player's labels, playback status and timeline, and can focus the existing resume or next button before full screen. Android sends Enter after the focus check. This works on the TV without ADB. The provider restores its own bookmark, including the episode, track and position. Local progress alone cannot force a seek when the offer is missing. A changed layout, a different provider or an older WebView without document-start scripts and web messaging can disable this integration. Normal player controls remain available.

Watchart treats a player end signal or 98% of a title at least five minutes long as completion. When the player has no resume offer and is on that same completed episode, Watchart can use its enabled next button. It does not guess episode or season numbers when the selection differs.

## Intro and ending shortcuts

On Android 8 or later, open **Settings** and enable either or both options, then select **Save**. Both default to off.

- **Автопропуск заставки** skips the intro when the player offers «Пропустить заставку».
- **Автопропуск концовки** skips credits or advances to the next episode when the player offers «Пропустить титры», «Пропустить концовку», «Следующая серия» or a numbered prompt such as «Далее 2 серия».

Watchart checks the position, color and Russian text of the visible button before tapping. Automatic checks pause while you use the menus or pause playback with the remote. Selecting a prompt lets you decide manually. Watchart does not estimate timestamps or choose an episode on its own. A different player layout or wording may prevent recognition.

## Catalog

The app expects the PoiskKino response format. It identifies title types using `isSeries` and unambiguous `type` values. It uses HTTPS trailer links from `videos.trailers`. Rights to the content remain with their respective holders.

The home screen includes original artwork for search suggestions. To regenerate it, run `java art/Artwork.java` from the project root.

## WatchArt Lab developer commands

Use Python 3.9+, JDK 17 and Android SDK 35 with Build Tools 35.0.0 and platform-tools. The helper prefers the local toolchain in `.tools/`, then the environment. Set `WATCHART_TV` in the environment or local `.env` to the authorized serial from `adb devices`. Network devices use `IP:port`.

```sh
python3 tools/lab.py build --offline
python3 tools/lab.py install --offline
python3 tools/lab.py diagnose
python3 tools/lab.py play --resume-id 557806 --seconds 25
```

- **build** runs unit tests and assembles the Lab debug APK. Omit `--offline` for a fresh cache. Check `dist/lab-build.log` for details. The Lab and regular builds share the debug output path.
- **install** includes build and checks the APK package before running `adb install -r`. It can stop a running Lab session. It does not launch playback.
- **diagnose** reads the latest available startup trace from the running Lab process and the most recent local progress record. These can refer to different titles. TV log buffers can expire.
- **play** sends one OK to the foreground Lab window. First focus Watch or Continue on the intended card. Playback can update history and continues after monitoring. Omit `--resume-id` for a timing-only test. The example ID is Suits. Use the source ID of the intended title. The command checks fullscreen and an advancing clock. With a resume ID it also compares saved season, episode and elapsed position against the previous record. Missing or inconsistent evidence returns a nonzero exit code. This is a consistency check, not proof of the exact initial frame or absence of on-screen errors.
