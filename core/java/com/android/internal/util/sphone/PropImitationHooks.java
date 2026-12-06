/*
 * Copyright (C) 2022 Paranoid Android
 * Copyright (C) 2024 Simple Phone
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

package com.android.internal.util.sphone;

import android.content.res.Resources;
import android.os.Build;
import android.os.SystemProperties;
import android.util.Log;

import com.android.internal.R;

import java.lang.reflect.Field;

/**
 * Presents a certified Pixel device profile to Google Play Services so that the
 * device reports as Play Protect certified (otherwise the Play Store refuses to
 * run and shows its "uncertified device" screen) and meets the Play Integrity
 * "basic" verdict.
 *
 * The spoof is applied to the whole {@code com.google.android.gms} package, i.e.
 * every GMS process. This is deliberate: Play Protect certification is decided
 * by the device check-in, which runs in the main/persistent GMS process, while
 * the integrity verdict is computed in the DroidGuard process
 * ({@code com.google.android.gms.unstable}). Scoping to GMS covers both.
 *
 * Crucially, no other app is touched: WhatsApp and every third-party app keep
 * the device's real, honest build properties. That matters because a globally
 * visible Pixel fingerprint (as was once baked into ro.build.fingerprint) is
 * flagged by WhatsApp as a spoof and blocks registration. Keeping the spoof
 * inside GMS gives Play its certified fingerprint while WhatsApp still sees the
 * real one.
 *
 * The profile is read from the framework string-array resource
 * {@code config_certifiedBuildProperties}, so it can be refreshed per device
 * via an overlay without touching this class. Each entry is "KEY:VALUE" where
 * KEY is a field of {@link Build} (or {@link Build.VERSION}).
 */
public final class PropImitationHooks {

    private static final String TAG = "PropImitationHooks";
    private static final boolean DEBUG = SystemProperties.getBoolean("debug.sphone.pihooks", false);

    private static final String PACKAGE_GMS = "com.google.android.gms";

    private static volatile String sProcessName;

    public static void setProps(String packageName, String processName) {
        if (packageName == null || processName == null) {
            return;
        }
        sProcessName = processName;

        // Only spoof inside Google Play Services; every other app (WhatsApp
        // included) must keep the device's real build properties.
        if (!PACKAGE_GMS.equals(packageName)) {
            return;
        }

        final String[] props;
        try {
            props = Resources.getSystem().getStringArray(R.array.config_certifiedBuildProperties);
        } catch (Resources.NotFoundException e) {
            Log.e(TAG, "config_certifiedBuildProperties not found", e);
            return;
        }
        if (props == null || props.length == 0) {
            dlog("No certified build properties configured; skipping");
            return;
        }

        dlog("Spoofing certified build props for " + processName);
        for (String entry : props) {
            if (entry == null) {
                continue;
            }
            final int sep = entry.indexOf(':');
            if (sep <= 0 || sep >= entry.length() - 1) {
                Log.w(TAG, "Ignoring malformed entry: " + entry);
                continue;
            }
            setPropValue(entry.substring(0, sep).trim(), entry.substring(sep + 1).trim());
        }
    }

    private static void setPropValue(String key, String value) {
        try {
            dlog("Setting Build." + key + " to " + value);
            final Field field = getBuildField(key);
            if (field == null) {
                return;
            }
            field.setAccessible(true);
            field.set(null, castValue(field, value));
            field.setAccessible(false);
        } catch (ReflectiveOperationException e) {
            Log.e(TAG, "Failed to set Build." + key, e);
        }
    }

    private static Object castValue(Field field, String value) {
        final Class<?> type = field.getType();
        if (int.class.equals(type) || Integer.class.equals(type)) {
            return Integer.parseInt(value);
        }
        if (long.class.equals(type) || Long.class.equals(type)) {
            return Long.parseLong(value);
        }
        if (boolean.class.equals(type) || Boolean.class.equals(type)) {
            return Boolean.parseBoolean(value);
        }
        return value;
    }

    private static Field getBuildField(String key) {
        try {
            return Build.class.getDeclaredField(key);
        } catch (NoSuchFieldException e) {
            // Fall through to Build.VERSION
        }
        try {
            return Build.VERSION.class.getDeclaredField(key);
        } catch (NoSuchFieldException e) {
            Log.w(TAG, "No Build field for " + key);
            return null;
        }
    }

    private static void dlog(String msg) {
        if (DEBUG) {
            Log.d(TAG, "[" + sProcessName + "] " + msg);
        }
    }

    private PropImitationHooks() {
    }
}
