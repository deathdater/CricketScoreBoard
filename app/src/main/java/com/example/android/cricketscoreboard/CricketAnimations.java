package com.example.android.cricketscoreboard;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.android.cricketscoreboard.scoring.DeliveryEvent;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent.DismissalType;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent.ExtraType;

/**
 * Centralized, non-blocking cricket motion &amp; celebration animation engine inspired by modern
 * live scoring apps. Every animation respects {@link UiPreferences#isAnimationsEnabled()} (default
 * {@code true}) and becomes an instant no-op when toggled off.
 */
public final class CricketAnimations {

    private static final String CALLOUT_TAG = "cricket_event_callout_banner";

    private CricketAnimations() {
    }

    public static boolean isEnabled(@Nullable Context context) {
        return context != null && UiPreferences.get(context).isAnimationsEnabled();
    }

    /**
     * Crisp spring pulse on live scoreboard numerals when runs are scored.
     */
    public static void animateScorePop(@Nullable View view) {
        if (view == null || !isEnabled(view.getContext())) return;
        view.animate().cancel();
        view.setScaleX(1f);
        view.setScaleY(1f);
        view.animate()
                .scaleX(1.14f)
                .scaleY(1.14f)
                .setDuration(120)
                .setInterpolator(new OvershootInterpolator(2.0f))
                .withEndAction(() -> view.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(140)
                        .setInterpolator(new DecelerateInterpolator())
                        .start())
                .start();
    }

    /**
     * Subtle tactile press bounce on the ball trigger button.
     */
    public static void animateBallTrigger(@Nullable View view) {
        if (view == null || !isEnabled(view.getContext())) return;
        view.animate().cancel();
        view.animate()
                .scaleX(0.90f)
                .scaleY(0.90f)
                .setDuration(75)
                .withEndAction(() -> view.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(140)
                        .setInterpolator(new OvershootInterpolator(2.2f))
                        .start())
                .start();
    }

    /**
     * Subtle leftward rewind nudge when undoing a delivery.
     */
    public static void animateUndoRewind(@Nullable View view) {
        if (view == null || !isEnabled(view.getContext())) return;
        float shift = dp(view.getContext(), 12);
        ObjectAnimator anim = ObjectAnimator.ofFloat(view, "translationX", 0f, -shift, 0f);
        anim.setDuration(220);
        anim.setInterpolator(new AccelerateDecelerateInterpolator());
        anim.start();
    }

    /**
     * Short horizontal impact shake when a wicket falls.
     */
    public static void animateWicketShake(@Nullable View view) {
        if (view == null || !isEnabled(view.getContext())) return;
        float d = dp(view.getContext(), 10);
        ObjectAnimator anim = ObjectAnimator.ofFloat(
                view, "translationX", 0f, -d, d, -d * 0.7f, d * 0.7f, -d * 0.3f, 0f);
        anim.setDuration(340);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.start();
    }

    /**
     * Smoothly animates a ProgressBar sweep (e.g. Current Over progress in Match Center).
     */
    public static void animateOverProgress(@Nullable ProgressBar bar, int targetProgress) {
        if (bar == null) return;
        if (!isEnabled(bar.getContext())) {
            bar.setProgress(targetProgress);
            return;
        }
        ObjectAnimator anim = ObjectAnimator.ofInt(bar, "progress", bar.getProgress(), targetProgress);
        anim.setDuration(240);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.start();
    }

    /**
     * Subtle fade + 8dp rise when switching dashboard tabs.
     */
    public static void animateTabReveal(@Nullable View view) {
        if (view == null || !isEnabled(view.getContext())) return;
        view.animate().cancel();
        view.setAlpha(0f);
        view.setTranslationY(dp(view.getContext(), 8));
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(190)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    /**
     * Subtle staggered card entrance for dynamic lists (capped so long lists stay instant).
     */
    public static void animateCardEntrance(@Nullable View view, int index) {
        if (view == null || !isEnabled(view.getContext())) return;
        if (index > 5) return;
        view.animate().cancel();
        view.setAlpha(0f);
        view.setTranslationY(dp(view.getContext(), 10));
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(index * 35L)
                .setDuration(200)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    /**
     * Inspects a recorded {@link DeliveryEvent} and fires the matching broadcast-style
     * non-blocking callout banner (FOUR, SIX, WICKET, FREE HIT, OVER COMPLETE) + scoreboard motion.
     */
    public static void celebrateDelivery(
            @Nullable Activity activity,
            @Nullable View scoreTarget,
            @NonNull DeliveryEvent event,
            boolean overJustCompleted) {
        if (activity == null || !isEnabled(activity)) return;

        if (event.dismissalType != DismissalType.NONE
                && event.dismissalType != DismissalType.RETIRED_HURT) {
            animateWicketShake(scoreTarget);
            showCalloutBanner(activity, "WICKET!  " + event.dismissalType.name().replace('_', ' '),
                    0xFFC92A2A, 0xFFFFFFFF);
            return;
        }

        if (event.runsOffBat >= 6) {
            animateScorePop(scoreTarget);
            showCalloutBanner(activity, "MAXIMUM SIX!  +6", 0xFF1E7E34, 0xFFFFFFFF);
            return;
        }

        if (event.runsOffBat == 4) {
            animateScorePop(scoreTarget);
            showCalloutBanner(activity, "CRACKING FOUR!  +4", 0xFF1C3D5A, 0xFFD4AF7A);
            return;
        }

        if (event.extraType == ExtraType.NO_BALL) {
            animateScorePop(scoreTarget);
            showCalloutBanner(activity, "NO-BALL • FREE HIT", 0xFF8C6A3E, 0xFFFFFFFF);
            return;
        }

        if (event.runsOffBat > 0 || event.extraRuns > 0 || event.extraType == ExtraType.WIDE) {
            animateScorePop(scoreTarget);
        }

        if (overJustCompleted) {
            showCalloutBanner(activity, "OVER COMPLETE", 0xFF12151A, 0xFFD4AF7A);
        }
    }

    /**
     * Displays a sleek, non-blocking floating pill callout at the top of the window
     * (never intercepts taps so rapid scoring is never slowed down).
     */
    public static void showCalloutBanner(
            @Nullable Activity activity,
            @NonNull String message,
            int backgroundColor,
            int textColor) {
        if (activity == null || activity.isFinishing() || !isEnabled(activity)) return;
        ViewGroup contentRoot = activity.findViewById(android.R.id.content);
        if (contentRoot == null) return;

        View existing = contentRoot.findViewWithTag(CALLOUT_TAG);
        if (existing != null) {
            existing.animate().cancel();
            contentRoot.removeView(existing);
        }

        TextView pill = new TextView(activity);
        pill.setTag(CALLOUT_TAG);
        pill.setText(message);
        pill.setTextColor(textColor);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        pill.setLetterSpacing(0.06f);
        pill.setGravity(Gravity.CENTER);
        pill.setClickable(false);
        pill.setFocusable(false);
        pill.setElevation(dp(activity, 8));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(backgroundColor);
        bg.setCornerRadius(dp(activity, 999));
        bg.setStroke((int) dp(activity, 1), 0x44FFFFFF);
        pill.setBackground(bg);

        int hPad = (int) dp(activity, 22);
        int vPad = (int) dp(activity, 10);
        pill.setPadding(hPad, vPad, hPad, vPad);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = (int) dp(activity, 76);
        pill.setLayoutParams(lp);

        pill.setAlpha(0f);
        pill.setScaleX(0.82f);
        pill.setScaleY(0.82f);
        pill.setTranslationY(-dp(activity, 18));
        contentRoot.addView(pill);

        pill.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(220)
                .setInterpolator(new OvershootInterpolator(1.6f))
                .withEndAction(() -> pill.animate()
                        .alpha(0f)
                        .translationY(-dp(activity, 14))
                        .setStartDelay(780)
                        .setDuration(240)
                        .setInterpolator(new DecelerateInterpolator())
                        .setListener(new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationEnd(Animator animation) {
                                if (pill.getParent() instanceof ViewGroup) {
                                    ((ViewGroup) pill.getParent()).removeView(pill);
                                }
                            }
                        })
                        .start())
                .start();
    }

    private static float dp(Context ctx, float dp) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics());
    }
}
