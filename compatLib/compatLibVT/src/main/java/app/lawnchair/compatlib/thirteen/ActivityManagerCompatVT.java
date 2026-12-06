package app.lawnchair.compatlib.thirteen;

import android.app.ActivityTaskManager;
import android.app.IActivityTaskManager;
import android.content.Intent;
import android.graphics.Rect;
import android.os.RemoteException;
import android.util.Log;
import android.view.IRecentsAnimationController;
import android.view.IRecentsAnimationRunner;
import android.view.RemoteAnimationTarget;
import android.window.TaskSnapshot;
import androidx.annotation.RequiresApi;
import app.lawnchair.compatlib.RecentsAnimationRunnerCompat;
import app.lawnchair.compatlib.twelve.ActivityManagerCompatVS;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

@RequiresApi(33)
public class ActivityManagerCompatVT extends ActivityManagerCompatVS {

    @Override
    public void startRecentsActivity(
            Intent intent, long eventTime, RecentsAnimationRunnerCompat runnerCompat) {
        IRecentsAnimationRunner runner = null;
        if (runnerCompat != null) {
            runner =
                    new IRecentsAnimationRunner.Stub() {
                        @Override
                        public void onAnimationStart(
                                IRecentsAnimationController controller,
                                RemoteAnimationTarget[] apps,
                                RemoteAnimationTarget[] wallpapers,
                                Rect homeContentInsets,
                                Rect minimizedHomeBounds) {
                            runnerCompat.onAnimationStart(
                                    controller,
                                    apps,
                                    wallpapers,
                                    homeContentInsets,
                                    minimizedHomeBounds);
                        }

                        @Override
                        public void onAnimationCanceled(
                                int[] taskIds, TaskSnapshot[] taskSnapshots) {
                            runnerCompat.onAnimationCanceled(taskIds, taskSnapshots);
                        }

                        @Override
                        public void onTasksAppeared(RemoteAnimationTarget[] apps) {
                            runnerCompat.onTasksAppeared(apps);
                        }
                    };
        }
        try {
            ActivityTaskManager.getService().startRecentsActivity(intent, eventTime, runner);
        } catch (RemoteException e) {
            Log.e(TAG, "Failed to cancel recents animation", e);
        }
    }

    @Override
    public TaskSnapshot getTaskSnapshot(
            int taskId, boolean isLowResolution, boolean takeSnapshotIfNeeded) {
        try {
            // The compile-time Android 13 API predates the third argument added in QPR1.
            Method method = IActivityTaskManager.class.getMethod(
                    "getTaskSnapshot", int.class, boolean.class, boolean.class);
            return (TaskSnapshot) method.invoke(
                    ActivityTaskManager.getService(), taskId, isLowResolution,
                    true /* takeSnapshotIfNeeded */);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            Log.e(TAG, "Failed to getTaskSnapshot", cause);
            return null;
        } catch (NoSuchMethodException | IllegalAccessException | SecurityException e) {
            try {
                return super.getTaskSnapshot(taskId, isLowResolution, takeSnapshotIfNeeded);
            } catch (NoSuchMethodError unavailable) {
                // Some QPR builds expose only the three-argument method.
                Log.w(TAG, "No accessible getTaskSnapshot method", e);
                return null;
            }
        }
    }
}
