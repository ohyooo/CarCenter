package com.ohyooo.my16ada.preview.ui

import android.content.Context
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.RowConnectionDetailBinding
import com.ohyooo.my16ada.databinding.ScreenConnectionDetailsBinding
import com.ohyooo.my16ada.preview.BaseViewModel
import com.ohyooo.my16ada.preview.ReviewRoute
import com.ohyooo.my16ada.preview.previewOfflineForDeviceTest
import com.ohyooo.my16ada.preview.settingsBinding
import com.ohyooo.my16ada.preview.updateSettingText
import com.ohyooo.my16ada.sdk.AndroidConnectionDetails
import com.ohyooo.my16ada.sdk.AndroidConnectionKind
import com.ohyooo.my16ada.sdk.CatalogCaller
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.InterfaceCatalog
import com.ohyooo.my16ada.sdk.Subscription
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch


internal class ConnectionDetailsPage {
    private class Visible(val list: ListView, val adapter: Rows) {
        val model = DetailsModel()
        var collection: Job? = null
        var read: Subscription? = null
    }


    private data class DetailsUi(val reading: Boolean = false, val rows: List<Row> = emptyList())

    private sealed interface DetailsIntent {
        data class Open(val kind: AndroidConnectionKind, val offline: Boolean, val placeholder: List<Row>) : DetailsIntent
        data class Received(val rows: List<Row>) : DetailsIntent
        data object Close : DetailsIntent
    }

    private class DetailsModel : BaseViewModel<DetailsUi>(DetailsUi()) {
        @IgnorableReturnValue
        fun dispatch(intent: DetailsIntent): AndroidConnectionKind? {
            when (intent) {
                is DetailsIntent.Open -> {
                    setState(DetailsUi(!intent.offline, intent.placeholder))
                    return intent.kind.takeUnless { intent.offline }
                }
                is DetailsIntent.Received -> if (state.value.reading) setState(DetailsUi(rows = intent.rows))
                DetailsIntent.Close -> setState(DetailsUi())
            }
            return null
        }
    }

    private var visible: Visible? = null

    fun attach(root: View, route: ReviewRoute, canRead: Boolean) {
        val offline = previewOfflineForDeviceTest
        val allowed = canRead || offline
        if (allowed && visible?.list === root) return
        clear()
        if (!allowed) return
        val kind = when (route) {
            ReviewRoute.WIFI_DETAILS -> AndroidConnectionKind.WIFI
            ReviewRoute.BLUETOOTH_DETAILS -> AndroidConnectionKind.BLUETOOTH
            else -> return
        }
        val list = root.settingsBinding(ScreenConnectionDetailsBinding::bind).root
        val context = root.context
        val label = if (offline) R.string.st_connection_offline else R.string.st_connection_reading
        val page = Visible(list, Rows(LayoutInflater.from(context)))
        visible = page
        val request = page.model.dispatch(DetailsIntent.Open(kind, offline, message(context, label)))
        val pageOwner = requireNotNull(root.findViewTreeLifecycleOwner())
        page.collection = pageOwner.lifecycleScope.launch {
            pageOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                page.model.state.collect { state ->
                    if (visible === page) render(page, state)
                }
            }
        }
        if (request == null) return
        val subscription = InterfaceCatalog.readLocalAndroidConnections(context, CatalogCaller.CONNECTION_DETAILS, request) { result ->
            if (visible !== page || !page.model.state.value.reading) return@readLocalAndroidConnections
            page.read = null
            page.model.dispatch(DetailsIntent.Received(rows(context, result)))
        }
        if (visible === page && page.model.state.value.reading) page.read = subscription else subscription.cancel()
    }

    private fun render(page: Visible, state: DetailsUi) {
        val attached = page.list.adapter === page.adapter
        page.adapter.update(state.rows, notify = attached)
        if (!attached) page.list.adapter = page.adapter
    }

    fun clear() {
        val page = visible ?: return
        visible = null
        page.collection?.cancel()
        page.collection = null
        page.read?.cancel()
        page.read = null
        page.model.dispatch(DetailsIntent.Close)

        page.list.adapter = null
        page.adapter.update(emptyList(), notify = false)
    }

    private fun message(context: Context, label: Int): List<Row> = listOf(Row(context.getText(label)))

    private fun rows(context: Context, result: AndroidConnectionDetails): List<Row> {
        if (result.sections.isEmpty()) {
            val reason = when (result.state) {
                DataState.DENIED -> R.string.st_connection_denied
                DataState.UNSUPPORTED -> R.string.st_connection_unsupported
                DataState.ERROR -> R.string.st_connection_failed
                else -> R.string.st_connection_unavailable
            }
            return message(context, reason)
        }
        return buildList {
            for (section in result.sections) {
                add(Row(section.label, section = true))
                section.rows.forEach { add(Row(it.label, it.value)) }
            }
        }
    }

    private data class Row(val label: CharSequence, val value: CharSequence? = null, val section: Boolean = false)

    private class Rows(private val inflater: LayoutInflater) : BaseAdapter() {
        private var rows = emptyList<Row>()

        fun update(snapshot: List<Row>, notify: Boolean) {
            if (rows === snapshot) return
            rows = snapshot
            if (notify) notifyDataSetChanged()
        }

        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Row = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView?.tag as? RowConnectionDetailBinding
                ?: RowConnectionDetailBinding.inflate(inflater, parent, false).also { it.root.tag = it }
            val item = getItem(position)
            row.connectionDetailLabel.updateSettingText(item.label)
            val typeface = if (item.section) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            if (row.connectionDetailLabel.typeface !== typeface) row.connectionDetailLabel.typeface = typeface
            val visibility = if (item.value == null) View.GONE else View.VISIBLE
            if (row.connectionDetailValue.visibility != visibility) row.connectionDetailValue.visibility = visibility
            row.connectionDetailValue.updateSettingText(item.value ?: "")
            return row.root
        }
    }
}
