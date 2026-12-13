package hotwirepagepool.demo

import hotwirepagepool.PagePoolActivity

class MainActivity : PagePoolActivity() {
    override val startLocation = BuildConfig.BASE_URL.removeSuffix("/") + BuildConfig.START_PATH
}
