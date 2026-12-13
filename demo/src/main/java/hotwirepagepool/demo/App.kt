package hotwirepagepool.demo

import android.app.Application
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.turbo.config.PathConfiguration

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Hotwire.config.debugLoggingEnabled = BuildConfig.DEBUG
        Hotwire.config.applicationUserAgentPrefix = BuildConfig.USER_AGENT_PREFIX
        Hotwire.loadPathConfiguration(this, PathConfiguration.Location(assetFilePath = "json/configuration.json"))
    }
}
