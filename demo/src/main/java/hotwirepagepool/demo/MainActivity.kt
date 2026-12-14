package hotwirepagepool.demo

import android.util.Log
import hotwirepagepool.PagePoolActivity

class MainActivity : PagePoolActivity() {
    override val startLocation = BuildConfig.BASE_URL.removeSuffix("/") + BuildConfig.START_PATH

    override fun onPageShown(navigatorName: String, url: String?) {
        Log.i("PagePoolDemo", "shown page=$navigatorName url=$url")
    }
}
