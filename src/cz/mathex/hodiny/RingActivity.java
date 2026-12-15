package cz.mathex.hodiny;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Calendar;

/**
 * Obrazovka zvonícího budíku – jen ovládání. Zvuk hraje RingService (i kdyby se tahle obrazovka
 * neotevřela). Libovolné tlačítko na hodinách = odložit.
 */
public class RingActivity extends Activity {
    private int alarmId;
    private boolean sent, task, math;
    private TextView muteT, muteSub, infoT;
    private LinearLayout muteB;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        alarmId = getIntent().getIntExtra("alarm_id", RingService.alarmId);
        RingService.ui = new java.lang.ref.WeakReference<Activity>(this);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = 1f;
        getWindow().setAttributes(lp);

        Ui.loadFonts(this);
        LinearLayout root = Ui.box(this, true);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.px(this, .067f), Ui.px(this, .0625f), Ui.px(this, .067f), Ui.px(this, .058f));

        LinearLayout center = Ui.box(this, true);
        center.setGravity(Gravity.CENTER);
        root.addView(center, Ui.lp(-1, 0, 1f));

        LinearLayout chip = Ui.box(this, false);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setBackground(Ui.round(Ui.AMBER_BG, Ui.px(this, .5f)));
        chip.setPadding(Ui.px(this, .033f), Ui.px(this, .015f), Ui.px(this, .033f), Ui.px(this, .015f));
        android.widget.ImageView bell = Ui.icon(this, R.drawable.ic_alarm, Ui.AMBER, .042f);
        chip.addView(bell);
        // zvoneček se třese
        android.animation.ObjectAnimator wob = android.animation.ObjectAnimator.ofFloat(bell, "rotation",
                0, -18, 16, -12, 8, 0, 0, 0);
        wob.setDuration(1100);
        wob.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        wob.start();
        TextView cl = Ui.text(this, "Budík", .035f, Ui.AMBER);
        cl.setTypeface(Ui.medium());
        chip.addView(cl, Ui.left(this, .02f));
        center.addView(chip, new LinearLayout.LayoutParams(-2, -2));

        Calendar c = Calendar.getInstance();
        TextView time = Ui.text(this, c.get(Calendar.HOUR_OF_DAY) + ":"
                + (c.get(Calendar.MINUTE) < 10 ? "0" : "") + c.get(Calendar.MINUTE), .41f, Ui.INK);
        time.setTypeface(Ui.display());
        time.setLetterSpacing(-0.04f);
        // za časem pulzují kruhy
        android.widget.FrameLayout tf = new android.widget.FrameLayout(this);
        tf.addView(new Pulse(this), new android.widget.FrameLayout.LayoutParams(-1, -1));
        time.setGravity(Gravity.CENTER);
        tf.addView(time, new android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        center.addView(tf, new LinearLayout.LayoutParams(-1, -2));
        android.animation.ObjectAnimator sx = android.animation.ObjectAnimator.ofFloat(time, "scaleX", 1f, 1.035f, 1f);
        android.animation.ObjectAnimator sy = android.animation.ObjectAnimator.ofFloat(time, "scaleY", 1f, 1.035f, 1f);
        for (android.animation.ObjectAnimator o : new android.animation.ObjectAnimator[]{sx, sy}) {
            o.setDuration(1100);
            o.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            o.start();
        }

        Alarms.Alarm me = Alarms.find(Alarms.load(this), alarmId);
        task = RingService.task || (me != null && me.task == Alarms.TASK_QR && WakeTask.configured(this));
        math = RingService.math || (me != null && me.task == Alarms.TASK_MATH);
        if (math) {
            buildMath();
            return;
        }
        if (task) cl.setText("Budík s úkolem");
        if (me != null && me.print) {
            LinearLayout pr = Ui.box(this, false);
            pr.setGravity(Gravity.CENTER_VERTICAL);
            pr.addView(Ui.icon(this, R.drawable.ic_printer, Ui.DIM, .0375f));
            pr.addView(Ui.text(this, task ? "po splnění úkolu se vytiskne ranní zpráva" : "po vypnutí se vytiskne ranní zpráva", .037f, Ui.DIM), Ui.left(this, .017f));
            center.addView(pr, Ui.top(this, .025f));
        }

        LinearLayout buttons = Ui.box(this, false);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Ui.px(this, .246f));
        bl.topMargin = Ui.px(this, .046f);
        root.addView(buttons, bl);

        if (task) {
            buildTaskButtons(buttons);
            setContentView(root);
            return;
        }

        LinearLayout snoozeB = Ui.box(this, true);
        snoozeB.setGravity(Gravity.CENTER);
        snoozeB.setBackground(Ui.tile(this, Ui.TILE, .058f));
        TextView st = Ui.text(this, "Odložit", .054f, Ui.INK);
        st.setTypeface(Ui.medium());
        st.setGravity(Gravity.CENTER);
        snoozeB.addView(st, new LinearLayout.LayoutParams(-2, -2));
        snoozeB.addView(Ui.text(this, "o " + Alarms.SNOOZE_MIN + " minut", .031f, Ui.DIM), Ui.top(this, .01f));
        snoozeB.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                snooze();
            }
        });
        buttons.addView(snoozeB, Ui.lp(0, -1, 1f));

        TextView stop = Ui.text(this, "Vypnout", .0625f, Ui.ON_AMBER);
        stop.setTypeface(Ui.medium());
        stop.setGravity(Gravity.CENTER);
        stop.setBackground(Ui.tile(this, Ui.AMBER, .058f));
        stop.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dismiss();
            }
        });
        LinearLayout.LayoutParams sl = Ui.lp(0, -1, 1.4f);
        sl.leftMargin = Ui.px(this, .033f);
        buttons.addView(stop, sl);

        setContentView(root);
    }

    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());

    @Override
    protected void onResume() {
        super.onResume();
        Ui.immersive(this);
        if (task && infoT != null) h.post(taskUi);
        if (RingService.math && !math) { // služba se rozjela až po otevření obrazovky
            recreate();
            return;
        }
        // služba se spouští asynchronně → chvíli počkat, než ověříme, že budík pořád zvoní
        h.postDelayed(new Runnable() {
            public void run() {
                if (!RingService.ringing && !isFinishing()) finish();
            }
        }, 3000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacksAndMessages(null);
    }



    // ------------------------------------------------------------------ budík s úkolem
    private void buildTaskButtons(LinearLayout buttons) {
        muteB = Ui.box(this, true);
        muteB.setGravity(Gravity.CENTER);
        muteB.setBackground(Ui.tile(this, Ui.TILE, .058f));
        muteT = Ui.text(this, "Ztlumit", .054f, Ui.INK);
        muteT.setTypeface(Ui.medium());
        muteT.setGravity(Gravity.CENTER);
        muteB.addView(muteT, new LinearLayout.LayoutParams(-2, -2));
        muteSub = Ui.text(this, "na minutu – dojdi ke QR", .031f, Ui.DIM);
        muteB.addView(muteSub, Ui.top(this, .01f));
        muteB.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                RingService.send(RingActivity.this, RingService.MUTE);
            }
        });
        buttons.addView(muteB, Ui.lp(0, -1, 1f));

        infoT = Ui.text(this, "", .045f, Ui.AMBER);
        infoT.setTypeface(Ui.medium());
        infoT.setGravity(Gravity.CENTER);
        infoT.setPadding(Ui.px(this, .03f), 0, Ui.px(this, .03f), 0);
        infoT.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (RingService.serverDown && !sent) {
                    sent = true;
                    RingService.send(RingActivity.this, RingService.EMERGENCY);
                    finish();
                }
            }
        });
        LinearLayout.LayoutParams il = Ui.lp(0, -1, 1.4f);
        il.leftMargin = Ui.px(this, .033f);
        buttons.addView(infoT, il);
    }

    private final Runnable taskUi = new Runnable() {
        public void run() {
            if (isFinishing()) return;
            long left = RingService.mutedUntil - System.currentTimeMillis();
            if (RingService.scanned) {
                muteT.setText("✓ QR");
                muteSub.setText("už nezvoní");
            } else if (left > 0) {
                long sec = left / 1000 + 1;
                muteT.setText("0:" + (sec < 10 ? "0" : "") + Math.min(59, sec));
                muteSub.setText("ztlumeno – běž ke QR");
            } else if (RingService.muteUsed) {
                muteT.setText("Ztlumit");
                muteSub.setText("už jen QR kód");
            }
            muteB.setAlpha(RingService.muteUsed && left <= 0 && !RingService.scanned ? .45f : 1f);
            if (RingService.serverDown) {
                infoT.setText("Server neodpovídá\nťukni = vypnout");
                infoT.setTextColor(0xFF1A0A0A);
                infoT.setBackground(Ui.tile(RingActivity.this, Ui.BAD, .058f));
            } else {
                infoT.setText(RingService.scanned ? "Teď 3 příklady\nv mobilu" : "Naskenuj QR kód\nv kuchyni");
                infoT.setTextColor(Ui.AMBER);
                infoT.setBackground(Ui.tile(RingActivity.this, Ui.AMBER_BG, .058f));
            }
            h.postDelayed(this, 500);
        }
    };

    // ------------------------------------------------------------------ 10 příkladů na hodinách
    private static final int MATH_COUNT = 10;
    private int done, answer;
    private TextView problemT, progressT;
    private final TextView[] opts = new TextView[4];
    private LinearLayout dots;
    private final java.util.Random rnd = new java.util.Random();

    private void buildMath() {
        LinearLayout root = Ui.box(this, true);
        root.setBackgroundColor(Ui.BG);
        int pad = Ui.px(this, .05f);
        root.setPadding(Ui.px(this, .067f), pad, Ui.px(this, .067f), pad);

        LinearLayout top = Ui.box(this, false);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Calendar c = Calendar.getInstance();
        TextView time = Ui.text(this, c.get(Calendar.HOUR_OF_DAY) + ":" + (c.get(Calendar.MINUTE) < 10 ? "0" : "")
                + c.get(Calendar.MINUTE), .075f, Ui.AMBER);
        time.setTypeface(Ui.display());
        top.addView(time);
        progressT = Ui.text(this, "", .04f, Ui.DIM);
        progressT.setGravity(Gravity.END);
        top.addView(progressT, Ui.lp(0, -2, 1f));
        root.addView(top);

        dots = Ui.box(this, false);
        dots.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < MATH_COUNT; i++) {
            View d = new View(this);
            LinearLayout.LayoutParams dl = Ui.lp(0, Ui.px(this, .018f), 1f);
            if (i > 0) dl.leftMargin = Ui.px(this, .012f);
            dots.addView(d, dl);
        }
        root.addView(dots, Ui.top(this, .02f));

        problemT = Ui.text(this, "", .16f, Ui.INK);
        problemT.setTypeface(Ui.display());
        problemT.setGravity(Gravity.CENTER);
        root.addView(problemT, Ui.lp(-1, 0, 1f));
        problemT.setGravity(Gravity.CENTER);

        for (int row = 0; row < 2; row++) {
            LinearLayout r = Ui.box(this, false);
            for (int col = 0; col < 2; col++) {
                final int idx = row * 2 + col;
                TextView o = Ui.text(this, "", .085f, Ui.INK);
                o.setTypeface(Ui.medium());
                o.setGravity(Gravity.CENTER);
                o.setBackground(Ui.tile(this, Ui.TILE, .05f));
                o.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        pick(idx);
                    }
                });
                LinearLayout.LayoutParams ol = Ui.lp(0, -1, 1f);
                if (col > 0) ol.leftMargin = Ui.px(this, .03f);
                r.addView(o, ol);
                opts[idx] = o;
            }
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, Ui.px(this, .17f));
            rl.topMargin = Ui.px(this, row == 0 ? 0 : .03f);
            root.addView(r, rl);
        }
        setContentView(root);
        nextProblem();
    }

    private void nextProblem() {
        String text;
        int k = rnd.nextInt(3);
        if (k == 0) {
            int a = 23 + rnd.nextInt(67), b = 12 + rnd.nextInt(68);
            text = a + " + " + b;
            answer = a + b;
        } else if (k == 1) {
            int a = 45 + rnd.nextInt(55), b = 12 + rnd.nextInt(a - 19);
            text = a + " − " + b;
            answer = a - b;
        } else {
            int a = 3 + rnd.nextInt(7), b = 11 + rnd.nextInt(9);
            text = a + " × " + b;
            answer = a * b;
        }
        problemT.setText(text + " = ?");
        // 3 špatné možnosti blízko správné (typické chyby: ±1, ±2, ±10)
        java.util.ArrayList<Integer> o = new java.util.ArrayList<Integer>();
        o.add(answer);
        int[] d = {1, -1, 2, -2, 10, -10, 9, 11, -9, -11, 3, -3};
        while (o.size() < 4) {
            int v = answer + d[rnd.nextInt(d.length)];
            if (v > 0 && !o.contains(v)) o.add(v);
        }
        java.util.Collections.shuffle(o, rnd);
        for (int i = 0; i < 4; i++) {
            opts[i].setText(String.valueOf(o.get(i)));
            opts[i].setTag(o.get(i));
            opts[i].setBackground(Ui.tile(this, Ui.TILE, .05f));
            opts[i].setTextColor(Ui.INK);
            opts[i].setEnabled(true);
        }
        progressT.setText("příklad " + (done + 1) + " z " + MATH_COUNT);
        for (int i = 0; i < MATH_COUNT; i++) {
            dots.getChildAt(i).setBackground(Ui.round(i < done ? Ui.TEAL : i == done ? Ui.AMBER : Ui.TILE, Ui.px(this, .01f)));
        }
    }

    private void pick(int idx) {
        if (sent) return;
        RingService.send(this, RingService.MATH_ACTIVE); // počítá → zvonění na 10 %, hlídání nečinnosti od znova
        boolean ok = ((Integer) opts[idx].getTag()) == answer;
        for (TextView o : opts) o.setEnabled(false);
        if (ok) {
            opts[idx].setBackground(Ui.tile(this, Ui.TEAL, .05f));
            opts[idx].setTextColor(0xFF0B1F1E);
            done++;
        } else {
            opts[idx].setBackground(Ui.tile(this, Ui.BAD, .05f));
            opts[idx].setTextColor(0xFF1A0A0A);
            for (TextView o : opts) if (((Integer) o.getTag()) == answer) { // ukázat správnou
                o.setBackground(Ui.tile(this, Ui.TEAL_BG, .05f));
                o.setTextColor(Ui.TEAL);
            }
            done = Math.max(0, done - 1); // chyba = o jeden zpátky
        }
        if (done >= MATH_COUNT) {
            sent = true;
            problemT.setText("Hotovo ☀");
            RingService.send(this, RingService.MATH_DONE);
            h.postDelayed(new Runnable() {
                public void run() {
                    finish();
                }
            }, 600);
            return;
        }
        h.postDelayed(new Runnable() {
            public void run() {
                if (!isFinishing()) nextProblem();
            }
        }, ok ? 280 : 900);
    }

    private void snooze() {
        if (math) return; // s příklady tlačítka na hodinách nic nedělají
        if (task) { // úkol: tlačítka na hodinách jen ztlumí
            RingService.send(this, RingService.MUTE);
            return;
        }
        if (sent) return;
        sent = true;
        RingService.send(this, RingService.SNOOZE);
        finish();
    }

    private void dismiss() {
        if (sent) return;
        sent = true;
        RingService.send(this, RingService.DISMISS);
        finish();
    }

    /** Příklady: jakékoli dotknutí obrazovky = počítá → zvonění hned na 10 %. */
    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (math && !sent && e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            RingService.send(this, RingService.MATH_ACTIVE);
        }
        return super.dispatchTouchEvent(e);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        snooze(); // hlasitost / mute na hodinách = odložit
        return true;
    }

    @Override
    public void onBackPressed() {
        if (math) return;
        snooze();
    }

    /** Kruhy, které se rozbíhají od středu v rytmu zvonění. */
    static final class Pulse extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final long start = android.os.SystemClock.uptimeMillis();

        Pulse(android.content.Context c) {
            super(c);
            p.setStyle(android.graphics.Paint.Style.FILL);
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight();
            long d = android.os.SystemClock.uptimeMillis() - start;
            float maxR = Math.max(w, h) * .6f;
            for (int i = 0; i < 3; i++) {
                float t = ((d + i * 733) % 2200) / 2200f;
                p.setColor(((int) (0x38 * (1 - t)) << 24) | (Ui.AMBER & 0xFFFFFF));
                c.drawCircle(w / 2, h / 2, h * .15f + maxR * t, p);
            }
            postInvalidateDelayed(40);
        }
    }
}
