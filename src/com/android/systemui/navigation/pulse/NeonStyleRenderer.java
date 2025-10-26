/*
 * Copyright (C) 2016 The DirtyUnicorns Project
 * Copyright (C) 2015 The CyanogenMod Project
 * Copyright (C) 2025 Lunaris AOSP
 * Copyright (C) 2025 DerpFest AOSP
 *
 * @author: Randall Rushing <randall.rushing@gmail.com>
 *
 * Contributions from The CyanogenMod Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package com.android.systemui.navigation.pulse;

import android.animation.ValueAnimator;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Handler;
import android.os.UserHandle;
import android.provider.Settings;

import androidx.core.graphics.ColorUtils;

public class NeonStyleRenderer extends Renderer {
    private static final int GRAVITY_BOTTOM = 0;
    private static final int GRAVITY_TOP = 1;
    private static final int GRAVITY_CENTER = 2;
    
    private static final int[] RAINBOW_COLORS = {
        0xFFFF0000, // Red
        0xFFFF7F00, // Orange
        0xFFFFFF00, // Yellow
        0xFF00FF00, // Green
        0xFF0000FF, // Blue
        0xFF4B0082, // Indigo
        0xFF9400D3, // Violet
        0xFFFF0000  // Red (to complete the cycle)
    };
    
    // Dual-layer rendering for neon effect
    private final Paint mGlowPaint;
    private final Paint mCorePaint;
    
    private int mUnitsOpacity = 255;
    private int mColor = Color.WHITE;
    private ValueAnimator[] mValueAnimators;
    private FFTAverage[] mFFTAverage;
    private float[] mFFTPoints;

    private int mDbFuzzFactor;
    private boolean mVertical;
    private int mWidth, mHeight, mUnits, mGravity;

    private boolean mSmoothingEnabled;
    private boolean mRounded;
    private boolean mCenterMirrored;
    private boolean mVerticalMirror;
    private boolean mUseGradient;
    
    // Gradient animation
    private ValueAnimator mGradientAnimator;
    private float mGradientRotation = 0f;
    private final CMRendererObserver mObserver;

    public NeonStyleRenderer(Context context, Handler handler, PulseView view,
            ColorController colorController) {
        super(context, handler, view, colorController);
        
        // Initialize glow paint (outer layer)
        mGlowPaint = new Paint();
        mGlowPaint.setAntiAlias(true);
        mGlowPaint.setStyle(Paint.Style.STROKE);
        mGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        mGlowPaint.setMaskFilter(new BlurMaskFilter(12f, BlurMaskFilter.Blur.NORMAL));
        
        // Initialize core paint (inner bright layer)
        mCorePaint = new Paint();
        mCorePaint.setAntiAlias(true);
        mCorePaint.setStyle(Paint.Style.STROKE);
        mCorePaint.setStrokeCap(Paint.Cap.ROUND);
        mCorePaint.setColor(Color.WHITE);
        
        mDbFuzzFactor = 5;
        mObserver = new CMRendererObserver(handler);
        mObserver.updateSettings();
        loadValueAnimators();
    }

    private void loadValueAnimators() {
        if (mValueAnimators != null) {
            stopAnimation(mValueAnimators.length);
        }
        mValueAnimators = new ValueAnimator[mUnits];
        final boolean isVertical = mVertical;
        for (int i = 0; i < mUnits; i++) {
            final int j;
            if (isVertical) {
                j = i * 4;
            } else {
                j = i * 4 + 1;
            }
            mValueAnimators[i] = new ValueAnimator();
            mValueAnimators[i].setDuration(128);
            mValueAnimators[i].addUpdateListener(animation -> {
                Object value = animation.getAnimatedValue();
                if (value instanceof Integer) {
                    mFFTPoints[j] = ((Integer) value).floatValue();
                } else if (value instanceof Float) {
                    mFFTPoints[j] = (Float) value;
                }
                postInvalidate();
            });
        }
    }

    private void stopAnimation(int index) {
        if (mValueAnimators == null) return;
        for (int i = 0; i < index; i++) {
            mValueAnimators[i].removeAllUpdateListeners();
            mValueAnimators[i].cancel();
        }
    }

    @Override
    public void onSizeChanged(int w, int h, int oldw, int oldh) {
        if (mView.getWidth() > 0 && mView.getHeight() > 0) {
            mWidth = mView.getWidth();
            mHeight = mView.getHeight();
            mVertical = mContext.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
            
            if (mFFTAverage == null || mFFTAverage.length != mUnits) {
                mFFTAverage = new FFTAverage[mUnits];
                for (int i = 0; i < mUnits; i++) {
                    mFFTAverage[i] = new FFTAverage();
                }
            }
            
            mFFTPoints = new float[mUnits * 4];
            if (mVertical) {
                setVerticalPoints();
            } else {
                setPortraitPoints();
            }
            
            loadValueAnimators();
            if (mUseGradient) {
                updateGradient();
            }
        }
    }

    private void setPortraitPoints() {
        float barUnit = mWidth / (float) mUnits;
        float barWidth = barUnit * 8f / 9f;
        barUnit = barWidth + (barUnit - barWidth) * mUnits / (mUnits - 1);
        
        // Set stroke width based on bar width for neon effect
        float coreWidth = (barWidth * 0.3f);
        float glowWidth = (barWidth * 0.8f);
        mCorePaint.setStrokeWidth(coreWidth);
        mGlowPaint.setStrokeWidth(glowWidth);
        
        // Update stroke caps based on rounded setting
        mCorePaint.setStrokeCap(mRounded ? Paint.Cap.ROUND : Paint.Cap.BUTT);
        mGlowPaint.setStrokeCap(mRounded ? Paint.Cap.ROUND : Paint.Cap.BUTT);
        
        for (int i = 0; i < mUnits; i++) {
            mFFTPoints[i * 4] = mFFTPoints[i * 4 + 2] = i * barUnit + (barWidth / 2);
            mFFTPoints[i * 4 + 1] = mHeight;
            mFFTPoints[i * 4 + 3] = mHeight;
        }
    }

    private void setVerticalPoints() {
        float barUnit = mHeight / (float) mUnits;
        float barHeight = barUnit * 8f / 9f;
        barUnit = barHeight + (barUnit - barHeight) * mUnits / (mUnits - 1);
        
        // Set stroke width based on bar height for neon effect
        float coreWidth = (barHeight * 0.3f);
        float glowWidth = (barHeight * 0.8f);
        mCorePaint.setStrokeWidth(coreWidth);
        mGlowPaint.setStrokeWidth(glowWidth);
        
        // Update stroke caps based on rounded setting
        mCorePaint.setStrokeCap(mRounded ? Paint.Cap.ROUND : Paint.Cap.BUTT);
        mGlowPaint.setStrokeCap(mRounded ? Paint.Cap.ROUND : Paint.Cap.BUTT);
        
        for (int i = 0; i < mUnits; i++) {
            mFFTPoints[i * 4 + 1] = mFFTPoints[i * 4 + 3] = i * barUnit + (barHeight / 2);
            mFFTPoints[i * 4] = 0;
            mFFTPoints[i * 4 + 2] = 0;
        }
    }

    @Override
    public void onStreamAnalyzed(boolean isValid) {
        mIsValidStream = isValid;
    }

    @Override
    public void onFFTUpdate(byte[] fft) {
        if (fft == null || fft.length < mUnits * 2 + 2) return;
        
        int fudgeFactor = mKeyguardShowing ? 4 : 2;
        
        for (int i = 0; i < mUnits; i++) {
            if (i * 2 + 3 < fft.length) {
                int rfk = fft[i * 2 + 2];
                int ifk = fft[i * 2 + 3];
                int magnitude = (rfk * rfk + ifk * ifk);
                int dbValue = magnitude > 0 ? (int) (10 * Math.log10(magnitude)) : 0;
                
                if (mSmoothingEnabled) {
                    dbValue = mFFTAverage[i].average(dbValue);
                }
                
                int animVal = dbValue * fudgeFactor;
                if (mValueAnimators != null && mValueAnimators[i] != null) {
                    mValueAnimators[i].cancel();
                    mValueAnimators[i].setIntValues((int) mFFTPoints[mVertical ? i * 4 + 1 : i * 4 + 1], animVal);
                    mValueAnimators[i].start();
                }
            }
        }
    }

    @Override
    public void onUpdateColor(int color) {
        mColor = color;
        mUseGradient = false;
        stopGradientAnimation();
        mGlowPaint.setShader(null);
        mCorePaint.setShader(null);
        updateColors();
    }

    @Override
    public void onUpdateGradient() {
        mUseGradient = true;
        updateGradient();
        startGradientAnimation();
    }

    private void updateColors() {
        // Set glow paint color with transparency
        int r = Color.red(mColor);
        int g = Color.green(mColor);
        int b = Color.blue(mColor);
        mGlowPaint.setColor(Color.argb(180, r, g, b));
        
        // Core remains bright white
        mCorePaint.setColor(Color.WHITE);
    }

    private void updateGradient() {
        if (mWidth == 0 || mHeight == 0) {
            return;
        }

        if (mVertical) {
            // For vertical orientation, use horizontal gradient with animation
            float offset = (mGradientRotation / 360f) * mWidth;
            LinearGradient gradient = new LinearGradient(
                -offset, 0f, mWidth - offset, 0f,
                RAINBOW_COLORS, null, Shader.TileMode.REPEAT);
            mGlowPaint.setShader(gradient);
            mCorePaint.setShader(gradient);
        } else {
            // For horizontal orientation, use vertical gradient with animation
            float offset = (mGradientRotation / 360f) * mHeight;
            LinearGradient gradient = new LinearGradient(
                0f, -offset, 0f, mHeight - offset,
                RAINBOW_COLORS, null, Shader.TileMode.REPEAT);
            mGlowPaint.setShader(gradient);
            mCorePaint.setShader(gradient);
        }
    }

    private void startGradientAnimation() {
        if (!mUseGradient || mGlowPaint.getShader() == null || mWidth == 0 || mHeight == 0) return;
        if (mGradientAnimator != null && mGradientAnimator.isRunning()) return;

        mGradientAnimator = ValueAnimator.ofFloat(0f, 360f);
        mGradientAnimator.setDuration(3000); // 3 second cycle
        mGradientAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mGradientAnimator.setRepeatMode(ValueAnimator.RESTART);
        mGradientAnimator.setInterpolator(new android.view.animation.LinearInterpolator());
        mGradientAnimator.addUpdateListener(animation -> {
            mGradientRotation = (Float) animation.getAnimatedValue();
            updateGradient();
            postInvalidate();
        });
        mGradientAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                mGradientAnimator = null;
                mGradientRotation = 0f;
            }
            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                mGradientAnimator = null;
                mGradientRotation = 0f;
            }
        });
        mGradientAnimator.start();
    }

    private void stopGradientAnimation() {
        if (mGradientAnimator != null) {
            mGradientAnimator.cancel();
            mGradientAnimator = null;
        }
        mGradientRotation = 0f;
    }

    @Override
    public void draw(Canvas canvas) {
        if (mFFTPoints == null) return;
        
        canvas.scale(1, 1, mWidth / 2f, mHeight / 2f);
        
        // Apply gravity and mirroring effects
        applyGravityAndMirroring();
        
        // Draw neon bars with dual-layer effect
        for (int i = 0; i < mUnits; i++) {
            if (mVertical) {
                drawVerticalNeonBar(canvas, i);
            } else {
                drawHorizontalNeonBar(canvas, i);
            }
        }
    }

    private void drawHorizontalNeonBar(Canvas canvas, int index) {
        float x = mFFTPoints[index * 4];
        float y1 = mFFTPoints[index * 4 + 1];
        float y2 = mFFTPoints[index * 4 + 3];
        
        // Draw glow layer first (outer)
        canvas.drawLine(x, y1, x, y2, mGlowPaint);
        
        // Draw bright core on top
        canvas.drawLine(x, y1, x, y2, mCorePaint);
    }

    private void drawVerticalNeonBar(Canvas canvas, int index) {
        float x1 = mFFTPoints[index * 4];
        float y = mFFTPoints[index * 4 + 1];
        float x2 = mFFTPoints[index * 4 + 2];
        
        // Draw glow layer first (outer)
        canvas.drawLine(x1, y, x2, y, mGlowPaint);
        
        // Draw bright core on top
        canvas.drawLine(x1, y, x2, y, mCorePaint);
    }

    private void applyGravityAndMirroring() {
        if (mCenterMirrored) {
            // Mirror the bars from center
            for (int i = 0; i < mUnits; i++) {
                int mirrorIndex = mUnits - 1 - i;
                if (mirrorIndex != i && mirrorIndex >= 0) {
                    float avgHeight = (mFFTPoints[i * 4 + 1] + mFFTPoints[mirrorIndex * 4 + 1]) / 2;
                    mFFTPoints[i * 4 + 1] = avgHeight;
                    mFFTPoints[mirrorIndex * 4 + 1] = avgHeight;
                }
            }
        }
    }

    @Override
    public void destroy() {
        stopGradientAnimation();
        if (mValueAnimators != null) {
            stopAnimation(mValueAnimators.length);
        }
        if (mObserver != null) {
            mObserver.unregister();
        }
    }

    private class CMRendererObserver extends ContentObserver {
        CMRendererObserver(Handler handler) {
            super(handler);
        }

        void register() {
            ContentResolver resolver = mContext.getContentResolver();
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_SOLID_UNITS_COUNT),
                    false, this, UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_SOLID_UNITS_OPACITY),
                    false, this, UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_SOLID_UNITS_ROUNDED),
                    false, this, UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_SMOOTHING_ENABLED),
                    false, this, UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_CUSTOM_GRAVITY),
                    false, this, UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_CENTER_MIRRORED),
                    false, this, UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_VERTICAL_MIRROR),
                    false, this, UserHandle.USER_ALL);
        }

        void unregister() {
            mContext.getContentResolver().unregisterContentObserver(this);
        }

        void updateSettings() {
            ContentResolver resolver = mContext.getContentResolver();
            mUnits = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_SOLID_UNITS_COUNT, 64,
                    UserHandle.USER_CURRENT);
            mUnitsOpacity = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_SOLID_UNITS_OPACITY, 200,
                    UserHandle.USER_CURRENT);
            mSmoothingEnabled = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_SMOOTHING_ENABLED, 0,
                    UserHandle.USER_CURRENT) == 1;
            boolean rounded = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_SOLID_UNITS_ROUNDED, 0,
                    UserHandle.USER_CURRENT) == 1;
            mGravity = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_CUSTOM_GRAVITY, GRAVITY_BOTTOM,
                    UserHandle.USER_CURRENT);
            mCenterMirrored = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_CENTER_MIRRORED, 0,
                    UserHandle.USER_CURRENT) == 1;
            mVerticalMirror = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_VERTICAL_MIRROR, 0,
                    UserHandle.USER_CURRENT) == 1;
            
            if (rounded != mRounded) {
                // If only rounded setting changed, still need to update stroke cap
                mRounded = rounded;
                onSizeChanged(0, 0, 0, 0);
            } else {
                mRounded = rounded;
                onSizeChanged(0, 0, 0, 0);
            }
        }

        @Override
        public void onChange(boolean selfChange, Uri uri) {
            updateSettings();
        }
    }
}
