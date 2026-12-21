# hotwire-page-pool-android

The page pool for Hotwire Native Android: instant navigation by keeping several pages alive, each in its own WebView, and loading likely next pages out of sight. See [hotwire-page-pool](https://github.com/nicktanda/hotwire-page-pool) for what it does and how the site sets it up.

It depends only on Hotwire Native (`dev.hotwire:core` and `dev.hotwire:navigation-fragments` 1.2.5), and there is nothing to configure in the app: every setting comes from your Rails app's `config/initializers/hotwire_page_pool.rb`, through the pages it serves.

## Install

```groovy
dependencies {
    implementation "com.github.nicktanda:hotwire-page-pool-android:<tag or commit>"
}
```

Extend `PagePoolActivity` in place of `HotwireActivity`:

```kotlin
class MainActivity : PagePoolActivity() {
    override val startLocation = "https://example.com/app"
}
```

That's all. The activity:

- adds `page-pool: 2` to the user agent, so your site knows the app has the pool
- lays out the page containers
- uses `PagePoolWebFragment` as Hotwire's default web fragment
- trusts only the origin of `startLocation`: the pool's scripts and calls run on that origin only

The pool stays off until a page from your site says it's on, so an app pointed at a site without the gem behaves like any Hotwire Native app.

## When your app has more than pages

- **Your own layout**, such as a native tab bar: override `setContentView()` and include `@layout/hotwire_page_pool_pages` where the pages go.
- **Your own web fragment**: extend `PagePoolWebFragment` instead of `HotwireWebFragment`, and register it with `Hotwire.registerFragmentDestinations`.
- **Reacting to the pool**, for example to highlight the tab for the page on screen: override `onPageShown`, `onPageDropped`, `onPagesReset` or `onVisitError` in your activity.
- **Your own loading indicator** for a page loading behind the one on screen: override `showLoading` and `hideLoading`.
- **Opening a link from outside**, such as a notification: call `openFromOutside(url)`, so back returns to the page the person was on.

## Demo

`demo/` is a Hotwire Native app with the pool. Point it at a Rails app running the gem:

```sh
./gradlew :demo:installDebug -PdemoBaseUrl=http://10.0.2.2:3000 -PdemoStartPath=/app
```

## Page scripts

The scripts the pool injects into pages (`page-pool.js`, `page-pool-navigation.js`) are written in the hotwire-page-pool repository and copied here from a release:

```sh
bin/sync-page-scripts 0.1.0      # copy from a release
bin/sync-page-scripts --check    # CI: fail if the copies differ from the release in page-scripts.version
```

`page-pool-visits.js`, which hands Hotwire's visits to the pool, is Android's own.

## Tests

```sh
./gradlew :page-pool:testDebugUnitTest
```

## Licence

MIT
