package org.vosk.livesubtitle;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.RequiresApi;

import java.io.File;
import java.util.List;

/**
 * The last session while it is still a draft: its recording is kept until it has been laid out as a
 * book, so that a failed or interrupted layout can be repeated.
 */
@RequiresApi(Build.VERSION_CODES.Q)
final class PendingBook {
    private static final String URI = "draft_uri";
    private static final String NAME = "draft_name";
    private static final String TITLE = "draft_title";
    private static final String SUBTITLE = "draft_subtitle";
    private static final String LANGUAGE = "draft_language";
    private static final String PROBLEM = "draft_problem";
    /** Stands until the layout ends; found later, it means that the app was killed. */
    private static final String INTERRUPTED = "interrupted";

    final Uri uri;
    final String name;
    final String title;
    final String subtitle;
    final boolean polish;
    final boolean english;

    private PendingBook(SharedPreferences prefs) {
        uri = Uri.parse(prefs.getString(URI, ""));
        name = prefs.getString(NAME, "");
        title = prefs.getString(TITLE, "");
        subtitle = prefs.getString(SUBTITLE, "");
        String language = prefs.getString(LANGUAGE, "");
        polish = CaptionLanguage.POLISH.name().equals(language);
        english = CaptionLanguage.ENGLISH.name().equals(language);
    }

    static File recording(Context context) {
        return new File(context.getFilesDir(), "draft.pcm");
    }

    static void save(Context context, TranscriptWriter writer, CaptionLanguage language) {
        prefs(context).edit()
                .putString(URI, writer.uri().toString())
                .putString(NAME, writer.name())
                .putString(TITLE, writer.title())
                .putString(SUBTITLE, writer.subtitle())
                .putString(LANGUAGE, language.name())
                .commit();
    }

    /** @return null if the last session needs no layout */
    static PendingBook load(Context context) {
        SharedPreferences prefs = prefs(context);
        return prefs.contains(URI) && recording(context).length() > 0 ? new PendingBook(prefs) : null;
    }

    static void clear(Context context) {
        prefs(context).edit().remove(URI).remove(NAME).remove(TITLE).remove(SUBTITLE).remove(LANGUAGE)
                .remove(PROBLEM).commit();
        recording(context).delete();
    }

    static void setStarted(Context context) {
        setProblem(context, INTERRUPTED);
    }

    static void setProblem(Context context, String problem) {
        prefs(context).edit().putString(PROBLEM, problem).commit(); // must survive a crash right after
    }

    /** Why there is still only a draft, for the user. */
    static String problem(Context context) {
        String problem = prefs(context).getString(PROBLEM, "");
        return INTERRUPTED.equals(problem)
                ? context.getString(R.string.caption_layout_interrupted, exitReason(context)) : problem;
    }

    private static String exitReason(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            List<ApplicationExitInfo> exits = context.getSystemService(ActivityManager.class)
                    .getHistoricalProcessExitReasons(null, 0, 1);
            if (!exits.isEmpty()) {
                ApplicationExitInfo exit = exits.get(0);
                if (exit.getReason() == ApplicationExitInfo.REASON_LOW_MEMORY) {
                    return context.getString(R.string.caption_exit_memory);
                }
                return context.getString(R.string.caption_exit_code, exit.getReason(), exit.getStatus());
            }
        }
        return context.getString(R.string.caption_exit_unknown);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(CaptionService.PREFS, Context.MODE_PRIVATE);
    }
}
