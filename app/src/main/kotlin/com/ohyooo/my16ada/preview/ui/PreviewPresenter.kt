package com.ohyooo.my16ada.preview.ui

import android.os.SystemClock
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ohyooo.my16ada.preview.PreviewActivity
import com.ohyooo.my16ada.preview.PreviewUiState
import com.ohyooo.my16ada.preview.ReviewRoute.CAMERA_PREVIEW
import com.ohyooo.my16ada.preview.driving.DrivingRecordReview
import com.ohyooo.my16ada.preview.session.SessionRepository
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch


internal class PreviewPresenter(
    private val host: PreviewActivity,
    private val root: View,
    private val live: SessionRepository,
    private val observer: SessionRepository.Observer,
    private val records: DrivingRecordReview,
    private val snapshots: PreviewSnapshotSource,
) {
    private val model get() = host.viewModel
    private var deadline: Long? = null
    private val expiry = Runnable {
        deadline = null
        if (host.foreground) publish()
    }

    fun observe(onUpdate: () -> Unit) {
        host.lifecycleScope.launch {
            host.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    live.state.collect { frame ->
                        if (live.owns(observer) && !live.backgroundExpired() && frame !== model.state.value.session) {
                            publish()
                        }
                    }
                }
                model.state.map { it.update }.distinctUntilChanged().collect { onUpdate() }
            }
        }
    }

    fun publish(invalidate: Boolean = false) {
        val session = live.state.value
        if (live.owns(observer)) records.updateRecorderFailure(session.recorderFailed)
        val page = host.attachedPage ?: return
        val now = SystemClock.elapsedRealtime()
        model.present(session, snapshots.capture(page, host.navigation.sourceRoot, host.foreground), now, invalidate)
        val next = if (host.foreground) model.state.value.gear?.redrawAt else null
        if (next == deadline) return
        cancelExpiry()
        deadline = next
        if (next != null) root.postDelayed(expiry, (next - now).coerceAtLeast(1L))
    }

    fun cancelExpiry() {
        if (deadline != null) root.removeCallbacks(expiry)
        deadline = null
    }

    fun render(state: PreviewUiState) {
        if (!live.owns(observer) || live.backgroundExpired()) return
        val page = host.attachedPage ?: return
        val navigation = host.navigation
        if (state.page != page.id || state.sourceRoot != navigation.sourceRoot) return
        if (page.base != CAMERA_PREVIEW) navigation.updateSessionStatus(state)
        navigation.currentBinding?.render?.invoke(state)
    }
}
