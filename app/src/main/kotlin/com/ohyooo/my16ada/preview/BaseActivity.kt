package com.ohyooo.my16ada.preview

import android.app.Activity
import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

public abstract class BaseActivity : Activity(), LifecycleOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)

    @Suppress("DEPRECATION")
    private val nonConfiguration: NonConfiguration?
        get() = lastNonConfigurationInstance as? NonConfiguration

    protected val retainedPayload: Any? get() = nonConfiguration?.payload

    public final override val lifecycle: Lifecycle get() = registry

    public final override val viewModelStore: ViewModelStore by lazy(LazyThreadSafetyMode.NONE) {
        nonConfiguration?.store ?: ViewModelStore()
    }

    protected open fun retainPayload(): Any? = null

    @Deprecated("API 17 configuration recreation")
    public final override fun onRetainNonConfigurationInstance(): Any =
        NonConfiguration(viewModelStore, retainPayload())

    protected final override fun onCreate(savedInstanceState: Bundle?): Unit {
        super.onCreate(savedInstanceState)
        onActivityCreate(savedInstanceState)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    protected final override fun onStart(): Unit {
        super.onStart()
        onActivityStart()
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
    }

    protected final override fun onResume(): Unit {
        super.onResume()
        onActivityResume()
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    protected final override fun onPause(): Unit {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        onActivityPause()
        super.onPause()
    }

    protected final override fun onStop(): Unit {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        onActivityStop()
        super.onStop()
    }

    protected final override fun onDestroy(): Unit {
        try {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            onActivityDestroy()
        } finally {
            try {
                if (!isChangingConfigurations) viewModelStore.clear()
            } finally {
                super.onDestroy()
            }
        }
    }

    protected open fun onActivityCreate(savedInstanceState: Bundle?): Unit = Unit
    protected open fun onActivityStart(): Unit = Unit
    protected open fun onActivityResume(): Unit = Unit
    protected open fun onActivityPause(): Unit = Unit
    protected open fun onActivityStop(): Unit = Unit
    protected open fun onActivityDestroy(): Unit = Unit

    private class NonConfiguration(val store: ViewModelStore, val payload: Any?)
}
