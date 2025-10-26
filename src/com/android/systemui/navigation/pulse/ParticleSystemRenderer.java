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
 *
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
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.PointF;
import android.net.Uri;
import android.os.Handler;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;

import androidx.core.graphics.ColorUtils;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

public class ParticleSystemRenderer extends Renderer {
    private static final String TAG = "ParticleSystemRenderer";
    
    private static final int[] RAINBOW_COLORS = {
        0xFFFF0000, // Red
        0xFFFF7F00, // Orange
        0xFFFFFF00, // Yellow
        0xFF00FF00, // Green
        0xFF0000FF, // Blue
        0xFF4B0082, // Indigo
        0xFF9400D3, // Violet
    };
    private static final int GRAVITY_BOTTOM = 0;
    private static final int GRAVITY_TOP = 1;
    private static final int GRAVITY_CENTER = 2;
    
    // Particle system properties
    private final List<Particle> mParticles = new ArrayList<>();
    private final Random mRandom = new Random();
    private final Paint mParticlePaint;
    private final Paint mTrailPaint;
    
    // Audio reactive properties
    private float mAudioIntensity = 0f;
    private float mBassIntensity = 0f;
    private float mMidIntensity = 0f;
    private float mTrebleIntensity = 0f;
    
    // Particle system settings
    private int mMaxParticles;
    private float mParticleSize;
    private float mGravity = 0.2f;
    private float mDamping = 0.98f;
    private float mSpawnRate = 0.5f;
    private boolean mShowTrails = true;
    private boolean mShowConnections = false;
    private boolean mUseGradient = false;
    
    // View properties
    private int mWidth, mHeight;
    private boolean mVertical;
    private int mColor = Color.WHITE;
    private final CMRendererObserver mObserver;
    
    // Animation system
    private ValueAnimator mAnimation;
    private boolean mIsAnimating = false;

    public ParticleSystemRenderer(Context context, Handler handler, PulseView view,
            ColorController colorController) {
        super(context, handler, view, colorController);
        
        // Initialize particle paint
        mParticlePaint = new Paint();
        mParticlePaint.setAntiAlias(true);
        mParticlePaint.setStyle(Paint.Style.FILL);
        mParticlePaint.setColor(Color.WHITE);
        
        // Initialize trail paint
        mTrailPaint = new Paint();
        mTrailPaint.setAntiAlias(true);
        mTrailPaint.setStyle(Paint.Style.STROKE);
        mTrailPaint.setStrokeWidth(1f);
        mTrailPaint.setColor(Color.argb(100, 255, 255, 255));
        
        mObserver = new CMRendererObserver(handler);
        mObserver.updateSettings();
        mObserver.register();
    }

    @Override
    public void onSizeChanged(int w, int h, int oldw, int oldh) {
        mWidth = w;
        mHeight = h;
        mVertical = mContext.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        
        // Clear existing particles when size changes
        mParticles.clear();
        
        // Initialize particle system
        initializeParticleSystem();
    }

    private void initializeParticleSystem() {
        // Spawn initial particles
        for (int i = 0; i < mMaxParticles / 2; i++) {
            spawnParticle();
        }
    }

    private void spawnParticle() {
        if (mParticles.size() >= mMaxParticles) return;
        
        Particle particle = new Particle();
        
        // Random spawn position
        particle.x = mRandom.nextFloat() * mWidth;
        particle.y = mRandom.nextFloat() * mHeight;
        
        // Random velocity
        particle.vx = (mRandom.nextFloat() - 0.5f) * 4f;
        particle.vy = (mRandom.nextFloat() - 0.5f) * 4f;
        
        // Particle properties
        particle.size = mParticleSize + mRandom.nextFloat() * 2f;
        particle.life = 1f;
        particle.maxLife = 1f;
        particle.color = mColor;
        particle.alpha = 255;
        
        // Audio-reactive properties
        particle.frequency = mRandom.nextFloat();
        particle.bassReactive = mRandom.nextFloat() < 0.3f;
        particle.midReactive = mRandom.nextFloat() < 0.4f;
        particle.trebleReactive = mRandom.nextFloat() < 0.3f;
        
        // Color variation based on frequency response
        particle.color = getParticleColor(particle);
        
        mParticles.add(particle);
    }

    @Override
    public void onStreamAnalyzed(boolean isValid) {
        mIsValidStream = isValid;
    }

    @Override
    public void onVisualizerLinkChanged(boolean linked) {
        if (!linked) {
            mColorController.stopLavaLamp();
        }
    }

    @Override
    public void onFFTUpdate(byte[] fft) {
        if (fft == null || fft.length < 32) return;
        
        // Analyze frequency spectrum
        analyzeFrequencySpectrum(fft);
        
        // Spawn particles based on audio intensity
        if (mAudioIntensity > 0.1f && mRandom.nextFloat() < mSpawnRate * mAudioIntensity) {
            spawnParticle();
        }
        
        // Start animation if not already running
        if (!mIsAnimating) {
            startAnimation();
        }
        
        // Start lava lamp if in lava lamp mode
        mColorController.startLavaLamp();
        
        // Update existing particles
        updateParticles();
        
        // Remove dead particles
        removeDeadParticles();
    }
    
    private void startAnimation() {
        if (mIsAnimating) return;
        
        mIsAnimating = true;
        mAnimation = ValueAnimator.ofFloat(0f, 1f);
        mAnimation.setDuration(16); // ~60fps
        mAnimation.setRepeatCount(ValueAnimator.INFINITE);
        mAnimation.addUpdateListener(animation -> {
            updateParticles();
            removeDeadParticles();
            postInvalidate();
        });
        mAnimation.start();
    }
    
    private void stopAnimation() {
        if (mAnimation != null) {
            mAnimation.cancel();
            mAnimation = null;
        }
        mIsAnimating = false;
    }

    private void analyzeFrequencySpectrum(byte[] fft) {
        // Bass frequencies (0-8)
        float bassSum = 0f;
        for (int i = 0; i < 8 && i * 2 + 3 < fft.length; i++) {
            int rfk = fft[i * 2 + 2];
            int ifk = fft[i * 2 + 3];
            bassSum += Math.sqrt(rfk * rfk + ifk * ifk);
        }
        mBassIntensity = Math.min(1f, bassSum / 100f);
        
        // Mid frequencies (8-24)
        float midSum = 0f;
        for (int i = 8; i < 24 && i * 2 + 3 < fft.length; i++) {
            int rfk = fft[i * 2 + 2];
            int ifk = fft[i * 2 + 3];
            midSum += Math.sqrt(rfk * rfk + ifk * ifk);
        }
        mMidIntensity = Math.min(1f, midSum / 100f);
        
        // Treble frequencies (24-32)
        float trebleSum = 0f;
        for (int i = 24; i < 32 && i * 2 + 3 < fft.length; i++) {
            int rfk = fft[i * 2 + 2];
            int ifk = fft[i * 2 + 3];
            trebleSum += Math.sqrt(rfk * rfk + ifk * ifk);
        }
        mTrebleIntensity = Math.min(1f, trebleSum / 100f);
        
        // Overall intensity
        mAudioIntensity = (mBassIntensity + mMidIntensity + mTrebleIntensity) / 3f;
    }

    private void updateParticles() {
        for (Particle particle : mParticles) {
            // Apply gravity
            particle.vy += mGravity;
            
            // Apply audio-reactive forces
            if (particle.bassReactive && mBassIntensity > 0.1f) {
                particle.vy -= mBassIntensity * 2f;
                particle.vx += (mRandom.nextFloat() - 0.5f) * mBassIntensity;
            }
            
            if (particle.midReactive && mMidIntensity > 0.1f) {
                particle.vx += (mRandom.nextFloat() - 0.5f) * mMidIntensity;
                particle.vy += (mRandom.nextFloat() - 0.5f) * mMidIntensity;
            }
            
            if (particle.trebleReactive && mTrebleIntensity > 0.1f) {
                particle.vx *= (1f + mTrebleIntensity * 0.1f);
                particle.vy *= (1f + mTrebleIntensity * 0.1f);
            }
            
            // Apply damping
            particle.vx *= mDamping;
            particle.vy *= mDamping;
            
            // Update position
            particle.x += particle.vx;
            particle.y += particle.vy;
            
            // Update life
            particle.life -= 0.01f;
            particle.alpha = (int) (255 * particle.life);
            
            // Bounce off walls
            if (particle.x < 0 || particle.x > mWidth) {
                particle.vx *= -0.8f;
                particle.x = Math.max(0, Math.min(mWidth, particle.x));
            }
            if (particle.y < 0 || particle.y > mHeight) {
                particle.vy *= -0.8f;
                particle.y = Math.max(0, Math.min(mHeight, particle.y));
            }
        }
    }

    private void removeDeadParticles() {
        Iterator<Particle> iterator = mParticles.iterator();
        while (iterator.hasNext()) {
            Particle particle = iterator.next();
            if (particle.life <= 0 || particle.alpha <= 0) {
                iterator.remove();
            }
        }
    }

    @Override
    public void onUpdateColor(int color) {
        mColor = color;
        mUseGradient = false;
        updateParticleColors();
    }

    @Override
    public void onUpdateGradient() {
        mUseGradient = true;
        updateParticleColors();
    }

    private void updateParticleColors() {
        // Update existing particles with new color variations
        for (Particle particle : mParticles) {
            particle.color = getParticleColor(particle);
        }
        
        // Update paint colors for new particles
        updatePaintColors();
    }
    
    private void updatePaintColors() {
        // Update particle paint with current color
        mParticlePaint.setColor(mColor);
        
        // Update trail paint with semi-transparent version
        int trailColor = Color.argb(50, Color.red(mColor), Color.green(mColor), Color.blue(mColor));
        mTrailPaint.setColor(trailColor);
    }
    
    private int getParticleColor(Particle particle) {
        if (mUseGradient) {
            // For gradient mode, use rainbow colors based on particle position
            // Use particle position to determine color
            float normalizedX = particle.x / mWidth;
            int colorIndex = (int) (normalizedX * (RAINBOW_COLORS.length - 1));
            colorIndex = Math.max(0, Math.min(RAINBOW_COLORS.length - 1, colorIndex));
            
            return RAINBOW_COLORS[colorIndex];
        }
        
        int baseColor = mColor;
        int r = Color.red(baseColor);
        int g = Color.green(baseColor);
        int b = Color.blue(baseColor);
        
        // Create color variations based on frequency response
        if (particle.bassReactive) {
            // Bass particles - warmer colors (more red/orange)
            return Color.argb(255, Math.min(255, r + 50), g, Math.max(0, b - 30));
        } else if (particle.midReactive) {
            // Mid particles - balanced colors (slight green tint)
            return Color.argb(255, r, Math.min(255, g + 30), b);
        } else if (particle.trebleReactive) {
            // Treble particles - cooler colors (more blue/cyan)
            return Color.argb(255, Math.max(0, r - 30), g, Math.min(255, b + 50));
        } else {
            // Default particles - use base color
            return baseColor;
        }
    }

    @Override
    public void draw(Canvas canvas) {
        if (mParticles.isEmpty()) return;
        
        // Draw particle trails if enabled
        if (mShowTrails) {
            drawParticleTrails(canvas);
        }
        
        // Draw particle connections if enabled
        if (mShowConnections) {
            drawParticleConnections(canvas);
        }
        
        // Draw particles
        drawParticles(canvas);
    }

    private void drawParticleTrails(Canvas canvas) {
        for (Particle particle : mParticles) {
            if (particle.life > 0.5f) {
                // Use particle's individual color for trail
                int trailColor = Color.argb(50, Color.red(particle.color), Color.green(particle.color), Color.blue(particle.color));
                mTrailPaint.setColor(trailColor);
                
                // Draw trail based on velocity
                float trailLength = (float) Math.min(20f, Math.sqrt(particle.vx * particle.vx + particle.vy * particle.vy) * 2f);
                float endX = particle.x - particle.vx * trailLength;
                float endY = particle.y - particle.vy * trailLength;
                
                canvas.drawLine(particle.x, particle.y, endX, endY, mTrailPaint);
            }
        }
    }

    private void drawParticleConnections(Canvas canvas) {
        mTrailPaint.setColor(Color.argb(30, Color.red(mColor), Color.green(mColor), Color.blue(mColor)));
        
        for (int i = 0; i < mParticles.size(); i++) {
            Particle p1 = mParticles.get(i);
            for (int j = i + 1; j < mParticles.size(); j++) {
                Particle p2 = mParticles.get(j);
                float distance = (float) Math.sqrt((p1.x - p2.x) * (p1.x - p2.x) + (p1.y - p2.y) * (p1.y - p2.y));
                
                if (distance < 100f) {
                    int alpha = (int) (30 * (1f - distance / 100f));
                    mTrailPaint.setAlpha(alpha);
                    canvas.drawLine(p1.x, p1.y, p2.x, p2.y, mTrailPaint);
                }
            }
        }
    }

    private void drawParticles(Canvas canvas) {
        for (Particle particle : mParticles) {
            if (particle.life > 0 && particle.alpha > 0) {
                mParticlePaint.setColor(particle.color);
                mParticlePaint.setAlpha(particle.alpha);
                
                // Draw particle as circle
                canvas.drawCircle(particle.x, particle.y, particle.size, mParticlePaint);
                
                // Add glow effect for larger particles
                if (particle.size > 4f) {
                    mParticlePaint.setAlpha(particle.alpha / 3);
                    canvas.drawCircle(particle.x, particle.y, particle.size * 1.5f, mParticlePaint);
                }
            }
        }
    }

    @Override
    public void destroy() {
        stopAnimation();
        mParticles.clear();
        if (mObserver != null) {
            mObserver.unregister();
        }
    }

    // Particle class
    private static class Particle {
        float x, y;           // Position
        float vx, vy;         // Velocity
        float size;           // Size
        float life;           // Life (0-1)
        float maxLife;        // Maximum life
        int color;            // Color
        int alpha;            // Alpha
        float frequency;      // Frequency response
        boolean bassReactive; // Reacts to bass
        boolean midReactive;  // Reacts to mid frequencies
        boolean trebleReactive; // Reacts to treble
    }

    private class CMRendererObserver extends ContentObserver {
        CMRendererObserver(Handler handler) {
            super(handler);
        }

        void register() {
            ContentResolver resolver = mContext.getContentResolver();
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_PARTICLE_COUNT),
                    false, this, UserHandle.USER_ALL);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.PULSE_PARTICLE_SIZE),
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
            mMaxParticles = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_PARTICLE_COUNT, 300,
                    UserHandle.USER_CURRENT);
            mParticleSize = (float) Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_PARTICLE_SIZE, 3,
                    UserHandle.USER_CURRENT);
            mSpawnRate = Settings.Secure.getIntForUser(resolver,
                    Settings.Secure.PULSE_SMOOTHING_ENABLED, 0,
                    UserHandle.USER_CURRENT) == 1 ? 0.5f : 0.3f;
            
            // Reinitialize particles when settings change
            if (mWidth > 0 && mHeight > 0) {
                mParticles.clear();
                initializeParticleSystem();
            }
        }

        @Override
        public void onChange(boolean selfChange, Uri uri) {
            updateSettings();
        }
    }
}
