
package com.ohyooo.my16ada.sdk


public enum class SdkWarning {
    AUDIO_STOP, PROVIDER_STOP, SUBSCRIBER_REMOVED, RELEASE_BUSY;

    internal fun report() {
        android.util.Log.w("MY16ADA", name)
        listener?.invoke(this)
    }

    public companion object {
        @Volatile public var listener: ((SdkWarning) -> Unit)? = null
    }
}
