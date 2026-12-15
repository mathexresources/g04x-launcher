package cz.mathex.hodiny;

import android.app.Activity;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.lang.ref.WeakReference;

/**
 * Zvonění budíku jako služba na popředí: zvuk hraje, i kdyby se obrazovka budíku neotevřela.
 * Obrazovka (RingActivity), oznámení i fyzická tlačítka jen posílají „odložit“ / „vypnout“.
 */
public class RingService extends Service {
    static final String START = "cz.mathex.hodiny.ring.START";
    static final String SNOOZE = "cz.mathex.hodiny.ring.SNOOZE";
    static final String DISMISS = "cz.mathex.hodiny.ring.DISMISS";
    static final String MUTE = "cz.mathex.hodiny.ring.MUTE";         // úkol: ztlumit na minutu
    static final String EMERGENCY = "cz.mathex.hodiny.ring.EMERGENCY"; // úkol: server nedostupný → vypnout

    static final long MUTE_MS = 60 * 1000L;
    static final long TASK_MAX = 30 * 60 * 1000L;     // úkol: nejdéle 30 min zvonění, pak ticho
    static final long TASK_SOLVE_MAX = 20 * 60 * 1000L; // po QR max 20 min na příklady, pak se vypne i tak
    static final long SERVER_DOWN = 45 * 1000L;       // tak dlouho bez odpovědi = nouzové vypnutí povoleno

    // stav úkolu (čte RingActivity)
    static volatile boolean task, muteUsed, serverDown, scanned;
    static volatile boolean math; // 10 příkladů přímo na hodinách
    static final String MATH_ACTIVE = "cz.mathex.hodiny.ring.MATH_ACTIVE";
    static final String MATH_DONE = "cz.mathex.hodiny.ring.MATH_DONE";
    static volatile long mutedUntil;
    private long taskStart, scannedAt, lastOk;
    private boolean taskStarted; // server už o budíku ví

    static final long AUTO_SNOOZE = 10 * 60 * 1000L;
    static final int MAX_AUTO_SNOOZES = 2;

    static volatile boolean ringing;
    static volatile int alarmId;
    static WeakReference<Activity> ui;

    private final Handler h = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private ToneGenerator tone;
    private AudioManager audio;
    private PowerManager.WakeLock wake;

    private final AudioManager.OnAudioFocusChangeListener focus = new AudioManager.OnAudioFocusChangeListener() {
        public void onAudioFocusChange(int change) {
        }
    };

    private final Runnable auto = new Runnable() {
        public void run() {
            autoSnooze();
        }
    };

    static void start(Context c, int id) {
        c.startService(new Intent(c, RingService.class).setAction(START).putExtra("alarm_id", id));
    }

    static void send(Context c, String action) {
        c.startService(new Intent(c, RingService.class).setAction(action));
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        String a = i != null ? i.getAction() : null;
        if (START.equals(a)) {
            alarmId = i.getIntExtra("alarm_id", 0);
            if (!ringing) {
                ringing = true;
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hodiny:ring");
                wake.setReferenceCounted(false);
                wake.acquire(AUTO_SNOOZE + 60000);
                Alarms.Alarm al = Alarms.find(Alarms.load(this), alarmId);
                int type = alarmId == 0 ? Prefs.get(this).getInt("test_task_type", 0) : al != null ? al.task : 0;
                Prefs.get(this).edit().remove("test_task_type").apply();
                task = type == Alarms.TASK_QR && WakeTask.configured(this);
                math = type == Alarms.TASK_MATH;
                muteUsed = serverDown = scanned = false;
                mutedUntil = 0;
                if (task || math) wake.acquire(TASK_MAX + 60000);
                foreground();
                startSound();
                if (task) startTask();
                else if (math) h.postDelayed(mathCap, TASK_MAX);
                else h.postDelayed(auto, AUTO_SNOOZE);
            }
        } else if (math && MATH_ACTIVE.equals(a)) {
            if (ringing) duck(); // počítá → na chvíli ztišit
        } else if (math && MATH_DONE.equals(a)) {
            if (ringing) dismiss(); // 10 příkladů hotovo
        } else if (math && (SNOOZE.equals(a) || DISMISS.equals(a) || MUTE.equals(a))) {
            // s příklady se budík neodkládá ani nevypíná jinak než jejich vyřešením
        } else if (task && (SNOOZE.equals(a) || MUTE.equals(a))) {
            if (ringing) mute(); // u úkolu se neodkládá, jen jednou ztlumí
        } else if (task && DISMISS.equals(a)) {
            // vypnout jde jen po vyřešení úkolu, nebo když server neodpovídá
            if (ringing && serverDown) emergency();
        } else if (EMERGENCY.equals(a)) {
            if (ringing && task && serverDown) emergency();
        } else if (SNOOZE.equals(a)) {
            if (ringing) {
                Prefs.get(this).edit().putInt("auto_snoozes", 0).apply(); // odložil člověk → je u budíku
                Alarms.snooze(this, alarmId);
                stopAll();
            }
        } else if (DISMISS.equals(a)) {
            if (ringing) dismiss();
        } else if (!ringing) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    // ------------------------------------------------------------------ budík s úkolem
    private void startTask() {
        taskStart = lastOk = System.currentTimeMillis();
        taskStarted = false;
        h.post(taskPoll);
    }

    private final Runnable taskPoll = new Runnable() {
        public void run() {
            if (!ringing || !task) return;
            final boolean first = !taskStarted;
            new Thread(new Runnable() {
                public void run() {
                    org.json.JSONObject st = first ? WakeTask.start(RingService.this, alarmId) : WakeTask.status(RingService.this);
                    if (st != null && !st.optBoolean("active") && !st.optBoolean("solved") && !first) {
                        st = WakeTask.start(RingService.this, alarmId); // server se mezitím restartoval
                    }
                    final org.json.JSONObject fs = st;
                    h.post(new Runnable() {
                        public void run() {
                            onTaskStatus(fs, first);
                        }
                    });
                }
            }).start();
        }
    };

    private void onTaskStatus(org.json.JSONObject st, boolean first) {
        if (!ringing || !task) return;
        long now = System.currentTimeMillis();
        if (st != null) {
            taskStarted = true;
            lastOk = now;
            serverDown = false;
            if (st.optBoolean("solved")) {
                dismiss(); // úkol splněn → ranní tisk, světlo, rádio
                return;
            }
            if (st.optBoolean("scanned") && !scanned) {
                scanned = true;
                scannedAt = now;
                stopSound(); // QR naskenován → už nezvoní, i když minuta uběhla
            }
        } else if (now - lastOk > SERVER_DOWN) {
            serverDown = true; // RingActivity nabídne nouzové vypnutí
        }
        if (scanned && now - scannedAt > TASK_SOLVE_MAX) { // příklady nedodělané, ale vzhůru je
            dismiss();
            return;
        }
        if (!scanned && now - taskStart > TASK_MAX) { // nikdo nereaguje – ať nezvoní donekonečna
            stopAll();
            return;
        }
        h.postDelayed(taskPoll, 2000);
    }

    // ------------------------------------------------------------------ příklady na hodinách
    private final Runnable unduck = new Runnable() {
        public void run() {
            try {
                if (player != null) player.setVolume(1f, 1f);
                else if (tone != null) tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, (int) TASK_MAX);
            } catch (Exception ignored) {
            }
        }
    };

    static final long MATH_IDLE = 30 * 1000L; // tak dlouho bez ťuknutí = asi usnul → zase naplno

    /** Jakmile začne počítat, zvonění klesne na 10 % (spolubydlící); 30 s bez ťuknutí → zase naplno. */
    private void duck() {
        try {
            if (player != null) player.setVolume(.1f, .1f);
            if (tone != null) tone.stopTone();
        } catch (Exception ignored) {
        }
        h.removeCallbacks(unduck);
        h.postDelayed(unduck, MATH_IDLE);
    }

    private final Runnable mathCap = new Runnable() {
        public void run() {
            if (ringing && math) stopAll(); // 30 min nikdo nepočítá – ať nezvoní donekonečna
        }
    };

    private void mute() {
        if (muteUsed || scanned) return;
        muteUsed = true;
        mutedUntil = System.currentTimeMillis() + MUTE_MS;
        pauseSound();
        h.postDelayed(new Runnable() {
            public void run() {
                mutedUntil = 0;
                if (ringing && task && !scanned) resumeSound(); // nestihl to → zvoní dál
            }
        }, MUTE_MS);
    }

    private void emergency() {
        new Thread(new Runnable() {
            public void run() {
                WakeTask.cancel(getApplicationContext());
            }
        }).start();
        dismiss();
    }

    private void pauseSound() {
        try {
            if (player != null) player.pause();
            if (tone != null) tone.stopTone();
        } catch (Exception ignored) {
        }
    }

    private void resumeSound() {
        try {
            if (player != null) player.start();
            else if (tone != null) tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, (int) TASK_MAX);
        } catch (Exception ignored) {
        }
    }

    private void stopSound() {
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
        if (tone != null) {
            tone.release();
            tone = null;
        }
        if (audio != null) audio.abandonAudioFocus(focus);
    }

    @SuppressWarnings("deprecation")
    private void foreground() {
        Intent open = new Intent(this, RingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openPi = PendingIntent.getActivity(this, 20, open, PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent snoozePi = PendingIntent.getService(this, 21,
                new Intent(this, RingService.class).setAction(SNOOZE), PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stopPi = PendingIntent.getService(this, 22,
                new Intent(this, RingService.class).setAction(DISMISS), PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder nb = new Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(task || math ? "⏰ Budík s úkolem" : "⏰ Budík")
                .setContentText(task ? "Naskenuj QR kód v kuchyni" : math ? "Vyřeš 10 příkladů" : "Ťukni pro otevření")
                .setCategory(Notification.CATEGORY_ALARM)
                .setPriority(Notification.PRIORITY_MAX)
                .setOngoing(true)
                .setContentIntent(openPi)
                .setFullScreenIntent(openPi, true); // druhá cesta, jak otevřít obrazovku budíku
        if (!task && !math) {
            nb.addAction(android.R.drawable.ic_media_pause, "Odložit", snoozePi)
                    .addAction(android.R.drawable.ic_lock_idle_alarm, "Vypnout", stopPi);
        }
        Notification n = nb.build();
        startForeground(43, n);
    }

    private void startSound() {
        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        audio.requestAudioFocus(focus, AudioManager.STREAM_ALARM, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM);
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) < max / 2) {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, Math.max(1, (int) (max * 0.7)), 0);
        }
        Uri[] candidates = {
                RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
        };
        for (Uri u : candidates) {
            if (u == null) continue;
            try {
                MediaPlayer p = new MediaPlayer();
                p.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
                p.setDataSource(this, u);
                p.setLooping(true);
                p.prepare();
                p.start();
                player = p;
                return;
            } catch (Exception ignored) {
            }
        }
        // žádný zvuk nenalezen – aspoň tónem
        try {
            tone = new ToneGenerator(AudioManager.STREAM_ALARM, 100);
            tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, (int) AUTO_SNOOZE);
        } catch (Exception ignored) {
        }
    }

    /** Nikdo nereaguje: 2× se budík sám odloží, potřetí ztichne (ať nezvoní celý víkend). */
    private void autoSnooze() {
        if (!ringing) return;
        int n = Prefs.get(this).getInt("auto_snoozes", 0);
        if (n >= MAX_AUTO_SNOOZES) {
            Prefs.get(this).edit().putInt("auto_snoozes", 0).apply();
            Alarms.clearSnooze(this);
            Alarms.schedule(this);
        } else {
            Prefs.get(this).edit().putInt("auto_snoozes", n + 1).apply();
            Alarms.snooze(this, alarmId);
        }
        stopAll();
    }

    private void dismiss() {
        Alarms.clearSnooze(this);
        Alarms.schedule(this);
        Alarms.Alarm a = Alarms.find(Alarms.load(this), alarmId);
        if (a != null && a.print) Prefs.printMorning(this, true); // výsledek ukáže toast
        if (Yeelight.configured(this) && Prefs.get(this).getBoolean("bulb_full_on_dismiss", true)) Yeelight.full(this);
        stopAll();
        startRadio(getApplicationContext());
    }

    /** Po vypnutí budíku pustit zvolenou stanici (Nastavení → Budík). */
    static void startRadio(final android.content.Context c) {
        android.content.SharedPreferences sp = Prefs.get(c);
        if (!sp.getBoolean("alarm_radio", false)) return;
        final String url = sp.getString("alarm_radio_url", "");
        if (url.length() == 0) return;
        final String name = sp.getString("alarm_radio_name", "Rádio");
        final String fav = sp.getString("alarm_radio_favicon", "");
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            public void run() {
                RadioService.play(c, name, url, fav);
            }
        }, 1500); // až zvonění uvolní zvuk
    }

    private void stopAll() {
        ringing = false;
        task = false;
        math = false;
        h.removeCallbacks(auto);
        h.removeCallbacks(mathCap);
        h.removeCallbacks(unduck);
        h.removeCallbacks(taskPoll);
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
        if (tone != null) {
            tone.release();
            tone = null;
        }
        if (audio != null) audio.abandonAudioFocus(focus);
        if (wake != null && wake.isHeld()) wake.release();
        Activity act = ui != null ? ui.get() : null;
        if (act != null) act.finish();
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (ringing) stopAll();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
