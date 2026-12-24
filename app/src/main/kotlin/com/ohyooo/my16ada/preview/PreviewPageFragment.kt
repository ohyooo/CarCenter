package com.ohyooo.my16ada.preview

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ohyooo.my16ada.preview.ui.BoundPage
import kotlinx.coroutines.launch

internal const val PAGE_ROUTE = "pageRoute"

internal class PreviewPageFragment : Fragment() {
    private val host get() = requireActivity() as PreviewActivity

    val route by lazy { ReviewRoute.valueOf(requireNotNull(requireArguments().getString(PAGE_ROUTE))) }
    var binding: BoundPage? = null
        private set

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
        FrameLayout(requireContext())

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        host.navigation.attachPage(this)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                host.viewModel.state.collect { state ->
                    if (state.page == route && host.navigation.currentContent?.parent === view) host.renderUi(state)
                }
            }
        }
    }

    fun bind(page: ReviewPage, renderer: (View, ReviewPage) -> BoundPage): BoundPage {
        val container = requireView() as FrameLayout
        val root = layoutInflater.inflate(page.layout, container, false)

        root.isSaveFromParentEnabled = false
        val content = renderer(root, page)
        binding = content
        container.addView(root)
        return content
    }

    fun clearContent() {
        binding = null
        (view as? FrameLayout)?.removeAllViews()
    }

    override fun onDestroyView() {
        host.navigation.detachPage(this)
        binding = null
        super.onDestroyView()
    }
}
