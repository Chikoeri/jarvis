package com.jarvis.app

import android.app.Application
import com.jarvis.app.settings.ModelLists
import com.jarvis.app.settings.SettingsStore
import com.jarvis.core.action.ActionSchema
import com.jarvis.core.action.ActionValidator
import com.jarvis.core.brain.BrainFactory
import com.jarvis.core.brain.HttpClients
import com.jarvis.core.brain.PromptBuilder
import com.jarvis.core.root.RootShell
import com.jarvis.core.security.KeyVault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** Process-wide graph: one schema, one validator, one prompt, one root shell, one settings store. */
class JarvisApp : Application() {

    lateinit var vault: KeyVault
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var modelLists: ModelLists
        private set
    lateinit var schema: ActionSchema
        private set
    lateinit var validator: ActionValidator
        private set
    lateinit var prompts: PromptBuilder
        private set
    lateinit var brains: BrainFactory
        private set
    lateinit var root: RootShell
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        vault = KeyVault(this)
        settings = SettingsStore(this, vault)
        modelLists = ModelLists(this, HttpClients.shared)
        schema = ActionSchema.load(this)
        validator = ActionValidator(schema)
        prompts = PromptBuilder.load(this)
        brains = BrainFactory(HttpClients.shared, schema, validator, prompts)
        root = RootShell(File(filesDir, "root_commands.log"))
    }

    companion object {
        lateinit var instance: JarvisApp
            private set

        private val _permissionTick = MutableStateFlow(0L)
        /** Bumped whenever a permission-relevant event happens, so banners re-read live state at once. */
        val permissionTick: StateFlow<Long> = _permissionTick

        fun permissionsChanged() {
            _permissionTick.value = System.nanoTime()
        }
    }
}
