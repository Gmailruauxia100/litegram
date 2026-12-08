package app.exteraless.settings;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;

/** Audio used only by Litegram's foreground message banner. */
enum BannerSound {
    LITEGRAM(R.string.LgSettings), SYSTEM(R.string.LgSystemSound),
    DISCORD(R.string.LgDiscordSound), CUSTOM(R.string.CustomSound);

    final int label;
    private static final String MODE = "litegram_banner_sound_mode";
    private static final String FILE = "litegram_banner_sound_file";

    BannerSound(int label) { this.label = label; }

    private static SharedPreferences prefs() { return MessagesController.getGlobalMainSettings(); }

    static BannerSound selected() {
        String mode = prefs().getString(MODE, "");
        for (BannerSound sound : values()) if (sound.name().equals(mode)) return sound;
        return LITEGRAM;
    }

    void select(Uri file) {
        Context context = ApplicationLoader.applicationContext;
        String oldFile = prefs().getString(FILE, null);
        SharedPreferences.Editor editor = prefs().edit().putString(MODE, name());
        if (this == CUSTOM) {
            context.getContentResolver().takePersistableUriPermission(file, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            editor.putString(FILE, file.toString());
        } else {
            editor.remove(FILE);
        }
        editor.apply();
        if (oldFile != null && !Uri.parse(oldFile).equals(file)) {
            try {
                context.getContentResolver().releasePersistableUriPermission(Uri.parse(oldFile), Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {
                // The provider may already have revoked access.
            }
        }
        play(true);
    }

    private Uri source(Context context) {
        if (this == SYSTEM) {
            return RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_NOTIFICATION) == null
                    ? null : Settings.System.DEFAULT_NOTIFICATION_URI;
        }
        if (this == CUSTOM) {
            String uri = prefs().getString(FILE, null);
            return uri == null ? null : Uri.parse(uri);
        }
        int resource = this == DISCORD ? R.raw.litegram_discord_message : R.raw.litegram_chime;
        return Uri.parse("android.resource://" + context.getPackageName() + "/" + resource);
    }

    private static final class Playback {
        static final DispatchQueue queue = new DispatchQueue("litegram-banner-sound");
        static MediaPlayer current;
        static long lastPlayed;
    }

    private static boolean audible(Context context) {
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        return audio != null && audio.getRingerMode() == AudioManager.RINGER_MODE_NORMAL
                && !ApplicationLoader.mainInterfacePaused && !SharedConfig.appLocked
                && !SharedConfig.isWaitingForPasscodeEnter && LitegramSettingsActivity.bannerOption("sound");
    }

    static void play(boolean preview) {
        Playback.queue.postRunnable(() -> {
            Context context = ApplicationLoader.applicationContext;
            long now = SystemClock.elapsedRealtime();
            if (!audible(context) || (!preview && now - Playback.lastPlayed < 1300)) return;
            Playback.lastPlayed = now;
            release(Playback.current);
            MediaPlayer player = new MediaPlayer();
            Playback.current = player;
            try {
                BannerSound choice = selected();
                Uri uri = choice.source(context);
                if (uri == null) {
                    release(player);
                    return;
                }
                player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
                if (choice == LITEGRAM) player.setVolume(.45f, .45f);
                player.setOnCompletionListener(BannerSound::release);
                player.setOnErrorListener((mp, what, extra) -> {
                    if (mp == Playback.current && preview) reportFailure();
                    release(mp);
                    return true;
                });
                player.setOnPreparedListener(mp -> {
                    if (mp != Playback.current || !audible(context) || choice != selected()) {
                        release(mp);
                        return;
                    }
                    mp.start();
                    Playback.queue.postRunnable(() -> release(mp), 5000);
                });
                player.setDataSource(context, uri);
                player.prepareAsync();
            } catch (Exception e) {
                release(player);
                if (preview) reportFailure();
            }
        });
    }

    static void reportFailure() {
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(ApplicationLoader.applicationContext,
                R.string.LgSoundUnavailable, Toast.LENGTH_SHORT).show());
    }

    private static void release(MediaPlayer player) {
        if (player != null && Playback.current == player) {
            Playback.current = null;
            player.release();
        }
    }
}
