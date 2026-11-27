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

import android.content.Context;
import android.content.res.Resources;
import android.os.Build;
import android.os.SystemProperties;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import com.android.internal.R;

import java.lang.reflect.Field;

/**
 * Presents a certified device profile to Google Play Services so that the
 * Play Integrity "basic" verdict is met, which several apps (e.g. WhatsApp)
 * now require before they allow sign-in. This only affects the GMS process
 * that computes the integrity verdict; all other apps keep the real build
 * properties.
 *
 * The active profile is resolved in this order:
 *   1. {@link Settings.Global} key {@link #SETTING_CERTIFIED_PROPS} — a remote
 *      override written by a privileged system app (SimpleConnect). This lets
 *      the profile be refreshed over the air, without an OTA, when Google
 *      blocks the shipped fingerprint.
 *   2. The framework string-array resource {@code config_certifiedBuildProperties}
 *      — the ship-time default, set per device via an overlay.
 *
 * Each entry is "KEY:VALUE" where KEY is a field of {@link Build} (or
 * {@link Build.VERSION}). In the setting, entries are newline-separated.
 */
public final class PropImitationHooks {

    private static final String TAG = "PropImitationHooks";
    private static final boolean DEBUG = SystemProperties.getBoolean("debug.sphone.pihooks", false);

    private static final String PACKAGE_GMS = "com.google.android.gms";
    private static final String PROCESS_GMS_UNSTABLE = PACKAGE_GMS + ".unstable";

    /** Remote override, written by a privileged app holding WRITE_SECURE_SETTINGS. */
    public static final String SETTING_CERTIFIED_PROPS = "sphone_certified_build_props";

    private static volatile String sProcessName;

    public static void setProps(Context context, String packageName, String processName) {
        if (packageName == null || processName == null) {
            return;
        }
        sProcessName = processName;

        // Only spoof inside the GMS process that runs the integrity check.
        if (!PACKAGE_GMS.equals(packageName) || !PROCESS_GMS_UNSTABLE.equals(processName)) {
            return;
        }

        final String[] entries = resolveProfile(context);
        if (entries == null || entries.length == 0) {
            dlog("No certified build properties configured; skipping");
            return;
        }

        dlog("Spoofing certified build props for " + processName);
        for (String entry : entries) {
            if (TextUtils.isEmpty(entry)) {
                continue;
            }
            final int sep = entry.indexOf(':');
            if (sep <= 0 || sep >= entry.length() - 1) {
                Log.w(TAG, "Ignoring malformed entry");
                continue;
            }
            setPropValue(entry.substring(0, sep).trim(), entry.substring(sep + 1).trim());
        }
    }

    /** Remote override first, then the ship-time overlay default. */
    private static String[] resolveProfile(Context context) {
        if (context != null) {
            try {
                final String override = Settings.Global.getString(
                        context.getContentResolver(), SETTING_CERTIFIED_PROPS);
                if (!TextUtils.isEmpty(override)) {
                    dlog("Using remote override from Settings.Global");
                    return override.split("\\n");
                }
            } catch (Exception e) {
                Log.w(TAG, "Could not read remote override", e);
            }
        }
        try {
            dlog("Using overlay default");
            return Resources.getSystem().getStringArray(R.array.config_certifiedBuildProperties);
        } catch (Resources.NotFoundException e) {
            Log.e(TAG, "config_certifiedBuildProperties not found", e);
            return null;
        }
    }

    private static void setPropValue(String key, String value) {
        try {
            dlog("Setting Build." + key);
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
