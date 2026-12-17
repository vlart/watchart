# Watchart 1.6.2 for Android TV

![Watchart banner](app/src/main/res/drawable-xhdpi/banner.png)

Watchart is a movie and TV series browser for home use, built with Kotlin and Jetpack Compose for TV. It requires Android TV or Google TV running Android 6.0 or later, with a system WebView. [Version 1.0 home screen on an emulator](docs/home.png).

After you select Watch, Watchart shows a loading screen with the movie or series title while its built-in browser loads the page. It sends the F key to the player to request full screen and retries once if needed. The loading screen fades out when the player enters full screen. Trailers open in the regular browser view.

If the page does not respond or the player has not entered full screen after 15 seconds, choose Retry, Show page, or Back. In the manual browser view, you can use the Full screen button, the player's own full-screen control, or an external browser. Watchart does not modify the site's content.

Version 1.1 updated the [icon](docs/watchart-icon.png), [TV banner](docs/watchart-banner.png), and header logo. If you already have Watchart 1.0 from this project, install the new APK as an update. You do not need to uninstall the existing app. To regenerate only the logo and banner, run `java art/Artwork.java brand` from the project root.

## Local configuration

To build from source, copy the [configuration template](.env.example) to `.env` in the project root if the file does not already exist. Fill in your own addresses before building. Use UTF-8 and one `NAME=value` entry per line, without quotes or spaces around the equals sign. Environment variables take precedence over `.env`. Gradle uses `.env.example` for any remaining values.

```sh
test -e .env || cp .env.example .env
```

| Variable | Purpose |
| --- | --- |
| `WATCHART_SEARCH_URL` | HTTPS search URL template with one `{query}` placeholder. The app encodes the query as UTF-8. |
| `WATCHART_DETAILS_URL` | HTTPS title details URL template with an `{id}` placeholder. |
| `WATCHART_FILM_URL`, `WATCHART_SERIES_URL` | Separate HTTPS viewing page templates with an `{id}` placeholder. |
| `WATCHART_CATALOG_SITE`, `WATCHART_KEY_BOT` | Optional catalog website address and bot name, including `@`, for the settings screen. |
| `WATCHART_TV`, `WATCHART_APK_SHA256` | Used only by the local [key transfer utility](tools/tv-key/README.md). |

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
| Right, then OK during an intro | With no selection, press Right to highlight “Пропустить заставку” (Skip intro), then OK to activate it. Left cancels the selection. You can also reach it with Left from Play. If the prompt is absent, Right during playback retains the player's normal behavior. |
| Up | Select the top row. Movies may have an audio menu. Series can have season, episode and audio menus. |
| Left / Right | Move between menus or controls in the selected row. |
| OK on a menu | Open the list. Use Up and Down to choose an item, then OK to confirm and return to the same menu. |
| Down from the top row or from playback | Focus Play/Pause in the bottom row. Use Left and Right to reach the timeline and other controls. |
| OK on the timeline | Enter seek mode. Left and Right ask the player to seek. OK returns to the bottom row. |
| Back | Cancel an open list or dismiss player settings. Otherwise return directly to the title details, including during loading. |

To check selection and cancellation, choose a different season and wait for the new episode list to load. The mint outline should remain on Season throughout loading, with no blue flash on Play. Watchart keeps keyboard focus on the native menu while the source changes and hands it back when the next command needs the web player. Press Right to select Episode. In long lists, navigation starts on the first item below the search box. Confirm an episode and repeat the check with a different audio track. Try pressing OK and Back in quick succession as well as pressing Back after the list is fully visible. The first Back should leave the previous choice intact and keep the player open. The next Back should return to the details.

During playback, Watchart clears its selection and hints after four seconds of inactivity. The timer is suspended while paused or choosing from a list. In **Settings** («Настройки»), toggle **Show hints** («Показывать подсказки») and select **Save**. The switch defaults to on and is stored separately from the API key. It controls Watchart's hints, including the loading screen tips. The external player handles its own tooltips and panel animations.

Watchart sends pointer and keyboard events to the built-in browser. On Android 8 and newer, it samples a horizontal line or a small area above the timeline in its own window to locate controls. Skip intro uses the position, colors and text layout of the Russian prompt observed on TCL. Watchart checks again before tapping the button. It never skips automatically. This shortcut requires Android 8 or newer. Samples stay in memory and are discarded immediately. Older devices use fixed positions. Control placement and shortcuts depend on the player layout tested on TCL. Check the outline before pressing OK if the layout changes.

- In the manual browser view, Left and Right move between available elements, OK activates them, and Up and Down scroll the page. At the top of the page, press Up or Menu to reach the browser toolbar. Supported controls depend on the site's player.

## Catalog

The app expects the PoiskKino response format. It identifies title types using `isSeries` and unambiguous `type` values. It uses HTTPS trailer links from `videos.trailers`. Rights to the content remain with their respective holders.

The home screen includes original artwork for search suggestions. To regenerate it, run `java art/Artwork.java` from the project root.
