package com.audev482.kefwidget

import android.app.Application
import com.audev482.kefwidget.data.DataStoreKefWidgetStorage
import com.audev482.kefwidget.data.DefaultKefSpeakerGateway
import com.audev482.kefwidget.data.KefWidgetRepository
import com.audev482.kefwidget.widget.KefWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class KefWidgetApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val repository: KefWidgetRepository by lazy {
        KefWidgetRepository(
            storage = DataStoreKefWidgetStorage(applicationContext),
            gateway = DefaultKefSpeakerGateway(),
            widgetUpdater = { state ->
                KefWidgetProvider.updateAllWidgets(applicationContext, state)
            }
        )
    }
}
