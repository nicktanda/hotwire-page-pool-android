package hotwirepagepool.demo

import android.app.Application
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.turbo.config.PathConfiguration
import dev.hotwire.navigation.config.defaultFragmentDestination
import dev.hotwire.navigation.config.registerFragmentDestinations

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Hotwire.config.debugLoggingEnabled = BuildConfig.DEBUG
        Hotwire.config.applicationUserAgentPrefix = BuildConfig.USER_AGENT_PREFIX
        Hotwire.loadPathConfiguration(this, PathConfiguration.Location(assetFilePath = "json/configuration.json"))
        Hotwire.defaultFragmentDestination = WebFragment::class
        Hotwire.registerFragmentDestinations(WebFragment::class)
    }
}
