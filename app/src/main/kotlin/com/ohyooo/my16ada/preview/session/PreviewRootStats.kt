package com.ohyooo.my16ada.preview.session

import android.content.Context
import com.ohyooo.my16ada.sdk.AccessStatus
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.SystemRequest
import com.ohyooo.my16ada.sdk.probe.ExecutionRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONObject


internal class PreviewRootStats(context: Context, private val changed: () -> Unit) {
    private val router = ExecutionRouter(context)
    private val scope = CoroutineScope(Dispatchers.Main)
    private var job: Job? = null
    val running: Boolean get() = job?.isActive == true
    var interfaces: Int? = null
        private set
    var mounts: Int? = null
        private set

    fun refresh() {
        if (running) return
        interfaces = null
        mounts = null
        router.setRootEnabled(true)
        job = scope.launch {
            val network = async { count(SystemRequest.NETWORK_COUNT) }
            val files = async { count(SystemRequest.INIT_MOUNTS) }
            interfaces = network.await()
            mounts = files.await()
            job = null
            changed()
        }
    }

    private suspend fun count(request: SystemRequest): Int? {
        val result = router.execute(request)
        if (result.status != AccessStatus.APP_GRANTED && result.status != AccessStatus.ROOT_GRANTED) return null
        val record = JSONObject(result.details)
        if (record.optString("valueState") != DataState.OK.name) return null
        return record.optInt("value", -1).takeIf { it >= 0 }
    }

    fun clear() {
        job?.cancel()
        job = null
        router.setRootEnabled(false)
        interfaces = null
        mounts = null
    }
}
