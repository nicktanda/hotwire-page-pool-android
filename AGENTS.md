# AGENTS.md

Instructions for coding agents. Most of this file is for an agent adding the page pool to someone else's Hotwire Native Android app. The last section is for an agent working on this repository.

The Rails app has to be set up first, with the gem: see the [hotwire-page-pool AGENTS.md](https://github.com/nicktanda/hotwire-page-pool/blob/main/AGENTS.md). The library reads every setting from the pages the site serves. With the site not set up, the app behaves exactly as it did before.

## Adding the page pool to an Android app

### Before you start

Check these, and stop and ask the person if any is false:

- The app uses Hotwire Native Android 1.2.5 (`dev.hotwire:core` and `dev.hotwire:navigation-fragments`). The library is pinned to that version.
- The app has a `HotwireActivity` with a single navigator. You know its start location.
- The app's minimum SDK is 28 or higher.

### 1. Add the dependency

The library is served by JitPack from the GitHub repository. Add JitPack to the repositories in `settings.gradle` (or `settings.gradle.kts`), after the ones already there:

```groovy
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url "https://jitpack.io" }
    }
}
```

Then replace the two Hotwire Native dependencies with the library, which brings them in. Use a release tag, or a commit from `main`:

```groovy
dependencies {
    implementation "com.github.nicktanda:hotwire-page-pool-android:<tag or commit>"
}
```

### 2. Switch the activity

Change the activity from `HotwireActivity` to `PagePoolActivity`, and give it the start location the navigator used:

```kotlin
class MainActivity : PagePoolActivity() {
    override val startLocation = "https://example.com/app"
}
```

Then remove what the library now does:

- `navigatorConfigurations()`: the library builds the navigators.
- `setContentView(R.layout.activity_main)` in `onCreate`, and that layout if nothing else uses it: the library lays out the pages.

If the app's layout has more than the navigator host, such as a native tab bar, keep it. Replace its `FragmentContainerView` for the navigator with `<include layout="@layout/hotwire_page_pool_pages" />`, and override `setContentView()`:

```kotlin
override fun setContentView() {
    setContentView(R.layout.activity_main)
}
```

Keep any `onCreate` code the app has, after `super.onCreate(savedInstanceState)`.

### 3. Switch the web fragment

If the app has its own web fragment, change it from `HotwireWebFragment` to `PagePoolWebFragment`. Keep its `@HotwireDestinationDeepLink` and its registration:

```kotlin
@HotwireDestinationDeepLink(uri = "hotwire://fragment/web")
class WebFragment : PagePoolWebFragment()
```

If the app has none, do nothing: the library makes `PagePoolWebFragment` the default.

### 4. Hook up what the app already has

Only where the app has these:

| The app has | Do this |
|---|---|
| A native tab bar that follows the page on screen | Override `onPageShown(navigatorName, url)` in the activity, and update the bar from `url`. |
| Deep links or notifications that open a page | Call `openFromOutside(url)` instead of routing the navigator, so back returns to the page the person was on. |
| Its own loading indicator | Override `showLoading(over)` and `hideLoading()`. |
| A user agent prefix it sets | Leave it. The library adds `page-pool: 2` after it. |

### 5. Check it

1. Build and install a debug build. The library only logs its decisions in a debuggable build.
2. Watch its log: `adb logcat -s PagePool`.
3. Launch the app and sign in. Expect `switched on`, then `spare started`.
4. Tap to another page, then go back. Expect `page loaded` for the first visit and `kept page shown` going back.

### When something doesn't work

| What you see | Why, and the fix |
|---|---|
| No `switched on` | The site isn't sending `page-pool-enabled`: check the Rails setup and its `enabled` setting. Or the device's WebView can't run scripts before the page's own (`WebViewFeature.DOCUMENT_START_SCRIPT`), so the library stays off on purpose. |
| `switched on` but no `spare started` | The site's `page-pool-config` has no spare path: check the gem's spare route is inside the app's scope. |
| Pages open as new screens instead of through the pool | The app's web fragment still extends `HotwireWebFragment`, or a fragment the app registered replaced the library's. |
| Two layouts, or a blank screen | The activity still calls `setContentView` with its old layout after `super.onCreate`. |

## Working on this repository

- Tests: `./gradlew :page-pool:testDebugUnitTest`. Demo app: `./gradlew :demo:assembleDebug`.
- JitPack builds the library with `jitpack.yml`. Check a change to `page-pool/build.gradle` still publishes with `./gradlew :page-pool:publishToMavenLocal`.
- The page scripts `page-pool.js` and `page-pool-navigation.js` in `page-pool/src/main/assets/hotwire-page-pool/` come from the hotwire-page-pool repository. Don't edit them here: change them there, then run `bin/sync-page-scripts <version>`. `page-pool-visits.js` is this repository's own.
- `PagePoolHotwireTest` pins Hotwire Native 1.2.5. Upgrading Hotwire means checking what that test and the pool rely on, not just bumping the version.
- Keep the library free of anything app-specific: settings come from the site's `page-pool-config`.
