/*
 * Copyright (C) 2016 The DirtyUnicorns Project
 *
 * @author: Randall Rushing <randall.rushing@gmail.com>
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
 * Base class of things that render eye candy
 *
 */

package com.android.systemui.navigation.pulse;

import android.content.Context;
import android.graphics.Canvas;
import android.os.Handler;
import android.view.WindowManager;

public abstract class Renderer implements VisualizerStreamHandler.Listener {
    protected Context mContext;
    protected Handler mHandler;
    protected PulseView mView;
    protected ColorController mColorController;
    protected boolean mIsValidStream;

    private long mPulseFPS;
    private long mPulseFPSToMs;
    private long mRenderCounter;

    protected boolean mKeyguardShowing;

    public Renderer(Context context, Handler handler, PulseView view, ColorController colorController) {
        mContext = context;
        mHandler = handler;
        mView = view;
        mColorController = colorController;
        mRenderCounter = System.currentTimeMillis();
        WindowManager wm = (WindowManager) mContext.getSystemService(Context.WINDOW_SERVICE);
        if (wm != null) {
            float refreshRate = wm.getDefaultDisplay().getRefreshRate();
            // Cap FPS at 60 to prevent stuttering on high refresh rate displays
            // The rendering pipeline (especially with bitmap operations) can't sustain higher rates
            mPulseFPS = (long) Math.min(refreshRate, 60f);
        } else {
            mPulseFPS = 60; // fallback to 60fps if WindowManager is unavailable
        }
        // Use floating point division for precision, then round to long
        mPulseFPSToMs = Math.round(1000f / mPulseFPS);
    }

    protected final void postInvalidate() {
        long mCurrentTime = System.currentTimeMillis();
        long mCurrentCounter = mCurrentTime - mRenderCounter;
        if (mCurrentCounter >= mPulseFPSToMs) {
            mRenderCounter = mCurrentTime;
            mView.postInvalidate();
        }
    }

    public void setKeyguardShowing(boolean showing) {
        mKeyguardShowing = showing;
        onSizeChanged(0, 0, 0, 0);
    }

    public abstract void draw(Canvas canvas);

    @Override
    public void onWaveFormUpdate(byte[] bytes) {}

    @Override
    public void onFFTUpdate(byte[] fft) {}

    public void onVisualizerLinkChanged(boolean linked) {}

    public void destroy() {}

    public void setLeftInLandscape(boolean leftInLandscape) {}

    public void onSizeChanged(int w, int h, int oldw, int oldh) {}

    public void onUpdateColor(int color) {}

    public void onUpdateGradient() {}

    public boolean isValidStream() { return mIsValidStream; }
}
