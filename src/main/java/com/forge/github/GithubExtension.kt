package com.forge.github

import androidx.compose.runtime.Composable
import com.rk.drawer.DrawerTab
import com.rk.drawer.ServiceTab
import com.rk.drawer.ServiceTabRegistry
import com.rk.extension.ExtensionAPI
import com.rk.extension.ExtensionContext
import com.rk.icons.Icon

class GithubExtension(context: ExtensionContext) : ExtensionAPI(context) {
    private var tab: GithubTab? = null

    override fun onLoad() {
        XedRes.init(context)
        TokenStore.settings = context.settings
        GithubManager.init(context.appContext)
        tab = GithubTab().also { ServiceTabRegistry.register(it) }
        GitIntegration.register()
        GitTabRestore.start()
    }

    override fun onDispose() {
        GitTabRestore.stop()
        GitIntegration.unregister()
        tab?.let { ServiceTabRegistry.unregister(it) }
        tab = null
        GitStatus.dispose()
        GithubManager.dispose()
        XedRes.dispose()
    }
}

class GithubTab : ServiceTab() {
    @Composable
    override fun Content(drawerTab: DrawerTab?) {
        GithubPanel()
    }

    override suspend fun getName(): String = "Forge"

    override suspend fun getIcon(): Icon = Icon.VectorIcon(Vectors.GitHub)
}
