package com.vortex.erp

import android.app.Application
import com.vortex.erp.ai.AiService
import com.vortex.erp.data.VortexDatabase
import com.vortex.erp.data.repository.VortexRepository
import com.vortex.erp.firebase.FirebaseSync
import com.vortex.erp.security.AuthManager
import com.vortex.erp.util.Prefs
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class VortexApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
        Log.e("VortexApp", "Error en tarea en segundo plano", e)
    })
    lateinit var repository: VortexRepository private set
    lateinit var prefs: Prefs private set
    lateinit var firebase: FirebaseSync private set
    lateinit var ai: AiService private set
    lateinit var auth: AuthManager private set

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        repository = VortexRepository(VortexDatabase.get(this))
        firebase = FirebaseSync(this, prefs, repository)
        ai = AiService(repository, prefs)
        auth = AuthManager(repository, prefs)
        firebase.init()
        // Sin datos precargados: el negocio inicia vacío y se configura en el primer arranque.
    }
}
