package dev.openfreellm.router

import android.app.Application
import dev.openfreellm.router.data.FreeLlmStore
import dev.openfreellm.router.data.SqliteFreeLlmStore
import dev.openfreellm.router.data.db.AppDatabase
import dev.openfreellm.router.data.security.KeyVaultCipher
import dev.openfreellm.router.engine.LlmProviderClient
import dev.openfreellm.router.engine.OkHttpProviderClient
import dev.openfreellm.router.engine.SmartRouter
import dev.openfreellm.router.gateway.LocalGatewayServer

class FreeLlmApiApp : Application() {

    lateinit var database: AppDatabase
        private set

    lateinit var store: FreeLlmStore
        private set

    lateinit var providerClient: LlmProviderClient
        private set

    lateinit var router: SmartRouter
        private set

    lateinit var gatewayServer: LocalGatewayServer
        private set

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase(this)
        store = SqliteFreeLlmStore(database, KeyVaultCipher())
        providerClient = OkHttpProviderClient()
        router = SmartRouter(store, providerClient)
        gatewayServer = LocalGatewayServer(store, router)
    }
}
