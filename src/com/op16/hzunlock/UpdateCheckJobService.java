package com.op16.hzunlock;

import android.app.job.JobParameters;
import android.app.job.JobService;

public class UpdateCheckJobService extends JobService {
    @Override
    public boolean onStartJob(final JobParameters params) {
        if (!GitHubUpdater.isAutoCheckEnabled(this)) {
            return false;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    GitHubUpdater.UpdateResult res = GitHubUpdater.checkForUpdates(getApplicationContext());
                    if (res.ok && res.hasUpdate) {
                        GitHubUpdater.showUpdateNotification(getApplicationContext(), res, false);
                    }
                } finally {
                    jobFinished(params, false);
                }
            }
        }, "OP16HzUpdateJob").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
