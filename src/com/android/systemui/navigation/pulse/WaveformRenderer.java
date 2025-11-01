/*
 * Copyright (C) 2016 The DirtyUnicorns Project
 * Copyright (C) 2015 The CyanogenMod Project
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
 */
package com.android.systemui.navigation.pulse;

import android.animation.ValueAnimator;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Handler;
import android.os.UserHandle;
import android.provider.Settings;
import androidx.core.graphics.ColorUtils;

public class WaveformRenderer extends Renderer {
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
    
    // Waveform visualization
    private final Paint mWaveformPaint;
    private final Paint mFillPaint;
    private final Path mWaveformPath;
    private final Path mFillPath;
    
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
    private boolean mShowFill;
    private boolean mShowOutline;
    private boolean mUseGradient;
    
    // Gradient animation
    private ValueAnimator mGradientAnimator;
    private float mGradientRotation = 0f;
    private float mStrokeWidth;
    private final CMRendererObserver mObserver;
    
    public WaveformRenderer(Context context, Handler handler, PulseView view, ColorController colorController) {
        super(context, handler, view, colorController);
        
        // Initialize waveform paint
        mWaveformPaint = new Paint();
        mWaveformPaint.setAntiAlias(true);
        mWaveformPaint.setStyle(Paint.Style.STROKE);
        mWaveformPaint.setStrokeCap(Paint.Cap.ROUND);
        mWaveformPaint.setStrokeWidth(mStrokeWidth);
        mWaveformPaint.setColor(Color.WHITE);
        
        // Initialize fill paint
        mFillPaint = new Paint();
        mFillPaint.setAntiAlias(true);
        mFillPaint.setStyle(Paint.Style.FILL);
        mFillPaint.setColor(Color.argb(100, 255, 255, 255));
        
        // Initialize paths
        mWaveformPath = new Path();
        mFillPath = new Path();
        
        mDbFuzzFactor = 5;
        mObserver = new CMRendererObserver(handler);
        mObserver.updateSettings();
        mObserver.register();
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
        
        // Use more detailed FFT data for sharper peaks
        int fudgeFactor = mKeyguardShowing ? 6 : 3;
        
        for (int i = 0; i < mUnits; i++) {
            if (i * 2 + 3 < fft.length) {
                int rfk = fft[i * 2 + 2];
                int ifk = fft[i * 2 + 3];
                int magnitude = (rfk * rfk + ifk * ifk);
                
                // More aggressive scaling for sharper peaks
                int dbValue = magnitude > 0 ? (int) (15 * Math.log10(magnitude)) : 0;
                
                // Less smoothing for more detailed peaks
                if (mSmoothingEnabled) {
                    dbValue = mFFTAverage[i].average(dbValue * 2) / 2;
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
        mWaveformPaint.setShader(null);
        mFillPaint.setShader(null);
        updateColors();
    }

    @Override
    public void onUpdateGradient() {
        mUseGradient = true;
        updateGradient();
        startGradientAnimation();
    }
    
    private void updateColors() {
        int r = Color.red(mColor);
        int g = Color.green(mColor);
        int b = Color.blue(mColor);
        
        // Update waveform outline color
        mWaveformPaint.setColor(Color.argb(mUnitsOpacity, r, g, b));
        
        // Update fill color with transparency
        mFillPaint.setColor(Color.argb(Math.min(100, mUnitsOpacity / 2), r, g, b));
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
            mWaveformPaint.setShader(gradient);
            mFillPaint.setShader(gradient);
        } else {
            // For horizontal orientation, use vertical gradient with animation
            float offset = (mGradientRotation / 360f) * mHeight;
            LinearGradient gradient = new LinearGradient(
                0f, -offset, 0f, mHeight - offset,
                RAINBOW_COLORS, null, Shader.TileMode.REPEAT);
            mWaveformPaint.setShader(gradient);
            mFillPaint.setShader(gradient);
        }
    }
    
    @Override
    public void draw(Canvas canvas) {
        if (mFFTPoints == null) return;
        
        canvas.scale(1, 1, mWidth / 2f, mHeight / 2f);
        
        // Apply gravity and mirroring effects
        applyGravityAndMirroring();
        
        // Build waveform path
        buildWaveformPath();
        
        // Draw fill first (if enabled)
        if (mShowFill) {
            canvas.drawPath(mFillPath, mFillPaint);
        }
        
        // Draw waveform outline (if enabled)
        if (mShowOutline) {
            canvas.drawPath(mWaveformPath, mWaveformPaint);
        }
    }
    
    private void buildWaveformPath() {
        mWaveformPath.reset();
        mFillPath.reset();
        
        if (mVertical) {
            buildVerticalWaveform();
        } else {
            buildHorizontalWaveform();
        }
    }
    
    private void buildHorizontalWaveform() {
        if (mUnits <= 0) return;
        
        // Ensure minimum baseline height (2dp converted to pixels)
        float minBaselineHeight = 2f * mContext.getResources().getDisplayMetrics().density;
        float baselineY = mHeight - minBaselineHeight;
        
        // Start the path
        float startX = mFFTPoints[0];
        float startY = Math.max(mFFTPoints[1], baselineY);
        
        mWaveformPath.moveTo(startX, startY);
        mFillPath.moveTo(startX, mHeight);
        mFillPath.lineTo(startX, startY);
        
        // Create detailed peaks with individual line segments
        for (int i = 1; i < mUnits; i++) {
            float x = mFFTPoints[i * 4];
            float y = Math.max(mFFTPoints[i * 4 + 1], baselineY);
            
            // Draw individual line segments for sharp peaks
            mWaveformPath.lineTo(x, y);
            mFillPath.lineTo(x, y);
        }
        
        // Close the fill path
        mFillPath.lineTo(mFFTPoints[(mUnits - 1) * 4], mHeight);
        mFillPath.close();
    }
    
    private void buildVerticalWaveform() {
        if (mUnits <= 0) return;
        
        // Ensure minimum baseline width (2dp converted to pixels)
        float minBaselineWidth = 2f * mContext.getResources().getDisplayMetrics().density;
        float baselineX = minBaselineWidth;
        
        // Start the path
        float startX = Math.max(mFFTPoints[0], baselineX);
        float startY = mFFTPoints[1];
        
        mWaveformPath.moveTo(startX, startY);
        mFillPath.moveTo(0, startY);
        mFillPath.lineTo(startX, startY);
        
        // Create detailed peaks with individual line segments
        for (int i = 1; i < mUnits; i++) {
            float x = Math.max(mFFTPoints[i * 4], baselineX);
            float y = mFFTPoints[i * 4 + 1];
            
            // Draw individual line segments for sharp peaks
            mWaveformPath.lineTo(x, y);
            mFillPath.lineTo(x, y);
        }
        
        // Close the fill path
        mFillPath.lineTo(0, mFFTPoints[(mUnits - 1) * 4 + 1]);
        mFillPath.close();
    }
    
    private void applyGravityAndMirroring() {
        if (mCenterMirrored) {
            // Mirror the waveform from center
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

    private void startGradientAnimation() {
        if (!mUseGradient || mWaveformPaint.getShader() == null || mWidth == 0 || mHeight == 0) return;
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
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_WAVEFORM_SHOW_FILL),
                    false, this, UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_WAVEFORM_SHOW_OUTLINE),
                    false, this, UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_WAVEFORM_STROKE_WIDTH),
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
            mRounded = Settings.Secure.getIntForUser(resolver,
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
            
            // Waveform-specific settings
            mShowFill = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_WAVEFORM_SHOW_FILL, 1,
                    UserHandle.USER_CURRENT) == 1;
            mShowOutline = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_WAVEFORM_SHOW_OUTLINE, 1,
                    UserHandle.USER_CURRENT) == 1;
            mStrokeWidth = (float) Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_WAVEFORM_STROKE_WIDTH, 3,
                    UserHandle.USER_CURRENT);
            
            // Update stroke width and cap
            mWaveformPaint.setStrokeWidth(mStrokeWidth);
            mWaveformPaint.setStrokeCap(mRounded ? Paint.Cap.ROUND : Paint.Cap.BUTT);
            
            onSizeChanged(0, 0, 0, 0);
        }
        
        @Override
        public void onChange(boolean selfChange, Uri uri) {
            updateSettings();
        }
    }
}
