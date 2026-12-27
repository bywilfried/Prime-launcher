package app.lawnchair.factory

import android.content.Context
import com.android.internal.annotations.Keep
import com.android.launcher3.widget.LauncherWidgetHolder
import com.android.launcher3.widget.ListenableAppWidgetHost.Companion.widgetHolderExecutor
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject

class LawnchairWidgetHolder @AssistedInject constructor(
    @Assisted("UI_CONTEXT") context: Context,
) : LauncherWidgetHolder(context) {

    // Keep lifecycle decisions and host calls on the same queue. LooperExecutor runs nested
    // calls inline, so a resume sees whether the previous start succeeded before deciding to retry.
    override fun startListening() = widgetHolderExecutor.execute { super.startListening() }

    override fun stopListening() = widgetHolderExecutor.execute { super.stopListening() }

    override fun setActivityStarted(isStarted: Boolean) = widgetHolderExecutor.execute {
        super.setActivityStarted(isStarted)
    }

    override fun setActivityResumed(isResumed: Boolean) = widgetHolderExecutor.execute {
        super.setActivityResumed(isResumed)
    }

    override fun setStateIsNormal(isNormal: Boolean) = widgetHolderExecutor.execute {
        super.setStateIsNormal(isNormal)
    }

    @Keep
    @AssistedFactory
    interface Factory : WidgetHolderFactory {
        override fun newInstance(@Assisted("UI_CONTEXT") context: Context): LauncherWidgetHolder
    }
}
