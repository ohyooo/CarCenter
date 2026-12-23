package com.ohyooo.my16ada.preview

import android.content.Context
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.RowConnectionDetailBinding
import com.ohyooo.my16ada.databinding.ScreenConnectionDetailsBinding
import com.ohyooo.my16ada.sdk.AndroidConnectionDetails
import com.ohyooo.my16ada.sdk.AndroidConnectionKind
import com.ohyooo.my16ada.sdk.CatalogCaller
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.InterfaceCatalog
import com.ohyooo.my16ada.sdk.Subscription


internal class ConnectionDetailsPage(private val changed: () -> Unit) {
    private class Visible(val list: ListView, val adapter: Rows, var rows: List<Row>)

    private var visible: Visible? = null
    private var read: Subscription? = null

    fun attach(root: View, route: ReviewRoute, canRead: Boolean) {
        if (visible?.list === root) return
        clear()
        val kind = when (route) {
            ReviewRoute.WIFI_DETAILS -> AndroidConnectionKind.WIFI
            ReviewRoute.BLUETOOTH_DETAILS -> AndroidConnectionKind.BLUETOOTH
            else -> return
        }
        val offline = previewOfflineForDeviceTest
        if (!canRead && !offline) return
        val list = ScreenConnectionDetailsBinding.bind(root).root
        val context = root.context
        val label = if (offline) R.string.st_connection_offline else R.string.st_connection_reading
        val page = Visible(list, Rows(LayoutInflater.from(context)), message(context, label))
        visible = page
        changed()
        if (offline) return
        read = InterfaceCatalog.readLocalAndroidConnections(context, CatalogCaller.CONNECTION_DETAILS, kind) { result ->
            if (visible !== page) return@readLocalAndroidConnections
            read = null
            page.rows = rows(context, result)
            changed()
        }
    }

    fun render(root: View) {
        val page = visible?.takeIf { it.list === root } ?: return
        page.adapter.update(page.rows)
        if (page.list.adapter !== page.adapter) page.list.adapter = page.adapter
    }

    fun clear() {
        val page = visible
        visible = null
        read?.cancel()
        read = null

        page?.let {
            it.rows = emptyList()
            it.list.adapter = null
            it.adapter.update(emptyList())
        }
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

        fun update(snapshot: List<Row>) {
            if (rows === snapshot) return
            rows = snapshot
            notifyDataSetChanged()
        }

        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Row = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView?.tag as? RowConnectionDetailBinding
                ?: RowConnectionDetailBinding.inflate(inflater, parent, false).also { it.root.tag = it }
            val item = getItem(position)
            row.connectionDetailLabel.text = item.label
            row.connectionDetailLabel.setTypeface(Typeface.DEFAULT, if (item.section) Typeface.BOLD else Typeface.NORMAL)
            row.connectionDetailValue.visibility = if (item.value == null) View.GONE else View.VISIBLE
            row.connectionDetailValue.text = item.value
            return row.root
        }
    }
}
