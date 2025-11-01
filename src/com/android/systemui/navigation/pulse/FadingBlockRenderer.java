/*
 * Copyright 2011, Felix Palmer
 * Copyright (C) 2014 The TeamEos Project
 * Copyright (C) 2016 The DirtyUnicorns Project
 *
 * AOSP Navigation implementation by
 * @author: Randall Rushing <randall.rushing@gmail.com>
 *
 * Licensed under the MIT license:
 * http://creativecommons.org/licenses/MIT/
 *
 * Old school FFT renderer adapted from
 * @link https://github.com/felixpalmer/android-visualizer
 *
 */

package com.android.systemui.navigation.pulse;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.database.ContentObserver;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.graphics.Bitmap.Config;
import android.graphics.PorterDuff.Mode;
import android.net.Uri;
import android.os.Handler;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.TypedValue;

public class FadingBlockRenderer extends Renderer {
    //private static final int DEF_PAINT_ALPHA = (byte) 188;
    private static final int DBFUZZ = 2;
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
    private byte[] mFFTBytes;
    private final Paint mPaint;
    private final Paint mFadePaint;
    private boolean mVertical;
    private FFTAverage[] mFFTAverage;
    private float[] mFFTPoints;
    private int mDivisions;
    private int mDbFuzzFactor;
    private Bitmap mCanvasBitmap;
    private Canvas mCanvas;
    private final Matrix mMatrix;
    private int mWidth;
    private int mHeight;
    private int mGravity;

    private final LegacySettingsObserver mObserver;
    private boolean mSmoothingEnabled;
    private boolean mCenterMirrored;
    private boolean mVerticalMirror;
    private boolean mUseGradient;
    
    // Gradient animation
    private ValueAnimator mGradientAnimator;
    private float mGradientRotation = 0f;
    private LinearGradient mCachedGradient;
    private final Matrix mGradientMatrix;
    private int mCachedGradientWidth;
    private int mCachedGradientHeight;

    public FadingBlockRenderer(Context context, Handler handler, PulseView view,
            ColorController colorController) {
        super(context, handler, view, colorController);
        mObserver = new LegacySettingsObserver(handler);
        mPaint = new Paint();
        mFadePaint = new Paint();
        mFadePaint.setColor(Color.argb(200, 255, 255, 255));
        mFadePaint.setXfermode(new PorterDuffXfermode(Mode.MULTIPLY));
        mMatrix = new Matrix();
        mGradientMatrix = new Matrix();
        mObserver.updateSettings();
        mPaint.setAntiAlias(true);
        onSizeChanged(0, 0, 0, 0);
    }

    @Override
    public void onStreamAnalyzed(boolean isValid) {
        mIsValidStream = isValid;
        if (isValid) {
            onSizeChanged(0, 0, 0, 0);
            mColorController.startLavaLamp();
        }
    }

    @Override
    public void onFFTUpdate(byte[] bytes) {
        if (bytes == null || mDivisions <= 0) return;
        int fudgeFactor = mKeyguardShowing ? mDbFuzzFactor * 4 : mDbFuzzFactor;
        mFFTBytes = bytes;
        if (mFFTPoints == null || mFFTPoints.length < mFFTBytes.length * 4) {
            mFFTPoints = new float[mFFTBytes.length * 4];
        }
        int divisionLength = mFFTBytes.length / mDivisions;
        if (divisionLength < 2) return;
        if (mSmoothingEnabled) {
            if (mFFTAverage == null || mFFTAverage.length != divisionLength) {
                setupFFTAverage(divisionLength);
            }
        } else {
            mFFTAverage = null;
        }
        int i = 0;
        for (; i < (mCenterMirrored ? (divisionLength / 2) : divisionLength); i++) {
            if (mVertical) {
                mFFTPoints[i * 4 + 1] = i * 4 * mDivisions;
                mFFTPoints[i * 4 + 3] = i * 4 * mDivisions;
            } else {
                mFFTPoints[i * 4] = i * 4 * mDivisions;
                mFFTPoints[i * 4 + 2] = i * 4 * mDivisions;
            }
            if ((mDivisions * i + 1) < mFFTBytes.length) {
                byte rfk = mFFTBytes[mDivisions * i];
                byte ifk = mFFTBytes[mDivisions * i + 1];
                float magnitude = (rfk * rfk + ifk * ifk);
                int dbValue = magnitude > 0 ? (int) (10 * Math.log10(magnitude)) : 0;
                if (mSmoothingEnabled) {
                    dbValue = mFFTAverage[i].average(dbValue);
                }
                if (mVertical) {
                    int correctionFactor = 1;
                    float startPoint = mWidth;
                    if (mGravity == GRAVITY_BOTTOM) {
                        startPoint = (float) mWidth;
                    } else if (mGravity == GRAVITY_TOP) {
                        startPoint = 0f;
                        correctionFactor *= -1;
                    } else if (mGravity == GRAVITY_CENTER) {
                        startPoint = (float) mWidth / 2f;
                    }
                    mFFTPoints[i * 4] = startPoint;
                    mFFTPoints[i * 4 + 2] = startPoint - correctionFactor * (dbValue * fudgeFactor + DBFUZZ);
                } else {
                    int correctionFactor = 1;
                    float startPoint = mHeight;
                    if (mGravity == GRAVITY_BOTTOM) {
                        startPoint = (float) mHeight;
                    } else if (mGravity == GRAVITY_TOP) {
                        startPoint = 0f;
                        correctionFactor *= -1;
                    } else if (mGravity == GRAVITY_CENTER) {
                        startPoint = (float) mHeight / 2f;
                    }
                    mFFTPoints[i * 4 + 1] = startPoint;
                    mFFTPoints[i * 4 + 3] = startPoint - correctionFactor * (dbValue * fudgeFactor + DBFUZZ);
                }
            }
        }
        if (mCenterMirrored) {
            for (int j = divisionLength / 2; j < divisionLength; j++) {
                int mirrorIndex = divisionLength - (j + 1 - divisionLength / 2);
                if (mVertical) {
                    mFFTPoints[j * 4 + 1] = j * 4 * mDivisions;
                    mFFTPoints[j * 4 + 3] = j * 4 * mDivisions;
                } else {
                    mFFTPoints[j * 4] = j * 4 * mDivisions;
                    mFFTPoints[j * 4 + 2] = j * 4 * mDivisions;
                }
                if ((mDivisions * mirrorIndex + 1) < mFFTBytes.length) {
                    byte rfk = mFFTBytes[mDivisions * mirrorIndex];
                    byte ifk = mFFTBytes[mDivisions * mirrorIndex + 1];
                    float magnitude = (rfk * rfk + ifk * ifk);
                    int dbValue = magnitude > 0 ? (int) (10 * Math.log10(magnitude)) : 0;
                    if (mSmoothingEnabled && mirrorIndex < mFFTAverage.length) {
                        dbValue = mFFTAverage[mirrorIndex].average(dbValue);
                    }
                    if (mVertical) {
                        int correctionFactor = 1;
                        float startPoint = mWidth;
                        if (mGravity == GRAVITY_BOTTOM) {
                            startPoint = (float) mWidth;
                        } else if (mGravity == GRAVITY_TOP) {
                            startPoint = 0f;
                            correctionFactor *= -1;
                        } else if (mGravity == GRAVITY_CENTER) {
                            startPoint = (float) mWidth / 2f;
                        }
                        mFFTPoints[j * 4] = startPoint;
                        mFFTPoints[j * 4 + 2] = startPoint - correctionFactor * (dbValue * fudgeFactor + DBFUZZ);
                    } else {
                        int correctionFactor = 1;
                        float startPoint = mHeight;
                        if (mGravity == GRAVITY_BOTTOM) {
                            startPoint = (float) mHeight;
                        } else if (mGravity == GRAVITY_TOP) {
                            startPoint = 0f;
                            correctionFactor *= -1;
                        } else if (mGravity == GRAVITY_CENTER) {
                            startPoint = (float) mHeight / 2f;
                        }
                        mFFTPoints[j * 4 + 1] = startPoint;
                        mFFTPoints[j * 4 + 3] = startPoint - correctionFactor * (dbValue * fudgeFactor + DBFUZZ);
                    }
                }
            }
        }
        if (mCanvas != null && mFFTPoints != null) {
            mCanvas.drawLines(mFFTPoints, mPaint);
            // Apply fade effect using MULTIPLY mode for the intended visual effect
            // Using drawPaint() is more efficient than drawColor() as it reuses the Paint object
            mCanvas.drawPaint(mFadePaint);
        }
        postInvalidate();
    }

    private void setupFFTAverage(int size) {
        mFFTAverage = new FFTAverage[size];
        for (int i = 0; i < size; i++) {
            mFFTAverage[i] = new FFTAverage();
        }
    }

    @Override
    public void onSizeChanged(int w, int h, int oldw, int oldh) {
        if (mView.getWidth() > 0 && mView.getHeight() > 0) {
            mWidth = mView.getWidth();
            mHeight = mView.getHeight();
            mVertical = mContext.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
            // Recycle old bitmap before creating new one to prevent memory leaks
            if (mCanvasBitmap != null && !mCanvasBitmap.isRecycled()) {
                mCanvasBitmap.recycle();
            }
            mCanvasBitmap = Bitmap.createBitmap(mWidth, mHeight, Config.ARGB_8888);
            mCanvas = new Canvas(mCanvasBitmap);
            // New bitmap is already transparent, no need to clear
            if (mUseGradient) {
                updateGradient();
            }
        }
    }

    private void startGradientAnimation() {
        if (!mUseGradient || mPaint.getShader() == null || mWidth == 0 || mHeight == 0) return;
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
        mContext.getContentResolver().unregisterContentObserver(mObserver);
        mColorController.stopLavaLamp();
        mCanvasBitmap = null;
    }

    @Override
    public void onVisualizerLinkChanged(boolean linked) {
        if (!linked) {
            mColorController.stopLavaLamp();
        }
    }

    @Override
    public void onUpdateColor(int color) {
        mUseGradient = false;
        stopGradientAnimation();
        mPaint.setShader(null);
        mCachedGradient = null;
        mCachedGradientWidth = 0;
        mCachedGradientHeight = 0;
        mPaint.setColor(color);
    }

    @Override
    public void onUpdateGradient() {
        mUseGradient = true;
        updateGradient();
        startGradientAnimation();
    }

    private void updateGradient() {
        if (mWidth == 0 || mHeight == 0) {
            return;
        }

        // Create gradient once and reuse it with Matrix transformation for better performance
        if (mCachedGradient == null || mCachedGradientWidth != mWidth || 
            mCachedGradientHeight != mHeight) {
            if (mVertical) {
                // For vertical orientation, create horizontal gradient that spans 2x width for seamless tiling
                mCachedGradient = new LinearGradient(
                    0f, 0f, mWidth * 2f, 0f,
                    RAINBOW_COLORS, null, Shader.TileMode.REPEAT);
            } else {
                // For horizontal orientation, create vertical gradient that spans 2x height for seamless tiling
                mCachedGradient = new LinearGradient(
                    0f, 0f, 0f, mHeight * 2f,
                    RAINBOW_COLORS, null, Shader.TileMode.REPEAT);
            }
            mCachedGradientWidth = mWidth;
            mCachedGradientHeight = mHeight;
            mPaint.setShader(mCachedGradient);
        }

        // Use Matrix to transform the shader instead of recreating it
        mGradientMatrix.reset();
        if (mVertical) {
            float offset = (mGradientRotation / 360f) * mWidth * 2f;
            mGradientMatrix.setTranslate(-offset, 0f);
        } else {
            float offset = (mGradientRotation / 360f) * mHeight * 2f;
            mGradientMatrix.setTranslate(0f, -offset);
        }
        if (mCachedGradient != null) {
            mCachedGradient.setLocalMatrix(mGradientMatrix);
        }
    }

    @Override
    public void draw(Canvas canvas) {
        canvas.scale(1, 1, mWidth / 2f, mHeight / 2f);
        canvas.drawBitmap(mCanvasBitmap, mMatrix, null);
        if (mVerticalMirror) {
            if (mVertical) {
                canvas.scale(-1, 1, mWidth / 2f, mHeight / 2f);
            } else {
                canvas.scale(1, -1, mWidth / 2f, mHeight / 2f);
            }
            canvas.drawBitmap(mCanvasBitmap, mMatrix, null);
        }
    }

    /*private int applyPaintAlphaToColor(int color) {
        int opaqueColor = Color.rgb(Color.red(color),
                Color.green(color), Color.blue(color));
        return (DEF_PAINT_ALPHA << 24) | (opaqueColor & 0x00ffffff);
    }*/

    private class LegacySettingsObserver extends ContentObserver {
        public LegacySettingsObserver(Handler handler) {
            super(handler);
            register();
        }

        void register() {
            ContentResolver resolver = mContext.getContentResolver();
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_CUSTOM_DIMEN), false, this,
                    UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_CUSTOM_DIV), false, this,
                    UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_FILLED_BLOCK_SIZE), false,
                    this,
                    UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_EMPTY_BLOCK_SIZE), false, this,
                    UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_CUSTOM_FUDGE_FACTOR), false,
                    this,
                    UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_SMOOTHING_ENABLED), false,
                    this,
                    UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_CENTER_MIRRORED), false,
                    this,
                    UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_CUSTOM_GRAVITY), false,
                    this,
                    UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_VERTICAL_MIRROR), false,
                    this,
                    UserHandle.USER_ALL);
        }

        @Override
        public void onChange(boolean selfChange, Uri uri) {
            updateSettings();
        }

        public void updateSettings() {
            ContentResolver resolver = mContext.getContentResolver();
            final Resources res = mContext.getResources();

            int emptyBlock = Settings.Secure.getIntForUser(
                    resolver, Settings.Secure.PULSE_EMPTY_BLOCK_SIZE, 1,
                    UserHandle.USER_CURRENT);
            int customDimen = Settings.Secure.getIntForUser(
                    resolver, Settings.Secure.PULSE_CUSTOM_DIMEN, 14,
                    UserHandle.USER_CURRENT);
            int numDivision = Settings.Secure.getIntForUser(
                    resolver, Settings.Secure.PULSE_CUSTOM_DIV, 16,
                    UserHandle.USER_CURRENT);
            int fudgeFactor = Settings.Secure.getIntForUser(
                    resolver, Settings.Secure.PULSE_CUSTOM_FUDGE_FACTOR, 4,
                    UserHandle.USER_CURRENT);
            int filledBlock = Settings.Secure.getIntForUser(
                    resolver, Settings.Secure.PULSE_FILLED_BLOCK_SIZE, 4,
                    UserHandle.USER_CURRENT);

            int mPathEffect1 = getLimitedDimenValue(filledBlock, 4, 8, res);
            int mPathEffect2 = getLimitedDimenValue(emptyBlock, 0, 4, res);
            mPaint.setPathEffect(null);
            mPaint.setPathEffect(new android.graphics.DashPathEffect(new float[] {
                    mPathEffect1,
                    mPathEffect2
            }, 0));
            mPaint.setStrokeWidth(getLimitedDimenValue(customDimen, 1, 30, res));
            mDivisions = validateDivision(numDivision);
            mDbFuzzFactor = Math.max(2, Math.min(6, fudgeFactor));

            mSmoothingEnabled = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_SMOOTHING_ENABLED, 0, UserHandle.USER_CURRENT) == 1;
            mCenterMirrored = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_CENTER_MIRRORED, 0, UserHandle.USER_CURRENT) == 1;
            mGravity = Settings.Secure.getIntForUser(
                    resolver, Settings.Secure.PULSE_CUSTOM_GRAVITY, 0, UserHandle.USER_CURRENT);
            mVerticalMirror = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_VERTICAL_MIRROR, 0, UserHandle.USER_CURRENT) == 1;
        }
    }

    private static int getLimitedDimenValue(int val, int min, int max, Resources res) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                Math.max(min, Math.min(max, val)), res.getDisplayMetrics());
    }

    private static int validateDivision(int val) {
        // if a bad value was passed from settings (not divisible by 2)
        // reset to default value of 16. Validate range.
        if (val % 2 != 0) {
            val = 16;
        }
        return Math.max(2, Math.min(44, val));
    }
}
