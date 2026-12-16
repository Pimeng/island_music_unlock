package io.github.pimeng.island.musicunlock

import android.app.Application
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class IslandApp : Application() {

    companion object {
        private val _serviceFlow = MutableStateFlow<XposedService?>(null)
        val serviceFlow: StateFlow<XposedService?> = _serviceFlow.asStateFlow()

        val currentService: XposedService?
            get() = _serviceFlow.value
    }

    override fun onCreate() {
        super.onCreate()
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                _serviceFlow.value = service
            }

            override fun onServiceDied(service: XposedService) {
                if (_serviceFlow.value == service) {
                    _serviceFlow.value = null
                }
            }
        })
    }
}
