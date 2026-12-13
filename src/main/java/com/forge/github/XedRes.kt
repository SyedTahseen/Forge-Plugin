package com.forge.github

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import com.rk.extension.AppResources
import com.rk.extension.ExtensionContext

internal object XedRes {
    @Volatile private var appContext: Context? = null
    @Volatile private var resources: AppResources? = null

    fun init(context: ExtensionContext) {
        appContext = context.appContext
        resources = context.appResources
    }

    fun dispose() {
        appContext = null
        resources = null
    }

    fun string(name: String, fallback: String): String = runCatching { resources?.getString(name) }.getOrNull() ?: fallback

    fun string(name: String, fallback: String, vararg args: Any?): String {
        val raw = runCatching { resources?.getString(name) }.getOrNull() ?: return fallback
        return runCatching { String.format(raw, *args) }.getOrDefault(fallback)
    }

    fun stringId(name: String): Int? = runCatching { resources?.getStringId(name) }.getOrNull()

    fun drawableId(name: String): Int? = runCatching { resources?.getDrawableId(name) }.getOrNull()

    fun vector(name: String): ImageVector? {
        val ctx = appContext ?: return null
        val id = drawableId(name) ?: return null
        return runCatching { ImageVector.vectorResource(theme = ctx.theme, res = ctx.resources, resId = id) }.getOrNull()
    }
}

@Composable
internal fun xs(name: String, fallback: String): String {
    val id = XedRes.stringId(name) ?: return fallback
    return stringResource(id)
}
