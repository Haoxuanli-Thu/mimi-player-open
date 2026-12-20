package app.mimi.player;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.os.Handler;
import android.os.Looper;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Future;

public final class RemoteSyncService extends JobService {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<Integer, Job> running = new HashMap<>();

    private static final class Job {
        Future<?> task;
    }

    @Override public boolean onStartJob(JobParameters params) {
        RemoteLibrary library = RemoteLibrary.get(this);
        if (!library.configured()) return false;
        int jobId = params.getJobId();
        boolean classification = jobId == RemoteLibrary.CLASSIFICATION_JOB_ID;
        Job job = new Job();
        running.put(jobId, job);
        job.task = (classification ? library.classificationWorker : library.worker).submit(() -> {
            boolean retry = false;
            try {
                if (classification) library.pushClassification();
                else library.sync();
            }
            catch (Exception failure) { retry = true; }
            boolean reschedule = retry;
            main.post(() -> {
                if (running.get(jobId) == job) {
                    running.remove(jobId);
                    jobFinished(params, reschedule);
                }
            });
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        Job job = running.remove(params.getJobId());
        if (job != null) job.task.cancel(true);
        return true;
    }
}
