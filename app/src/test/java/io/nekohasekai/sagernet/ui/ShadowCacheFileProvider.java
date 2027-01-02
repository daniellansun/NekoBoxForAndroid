package io.nekohasekai.sagernet.ui;

import android.content.Context;
import android.net.Uri;

import androidx.core.content.FileProvider;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.File;

/**
 * Deterministic Robolectric shadow for {@link FileProvider#getUriForFile} so
 * cross-test static {@code FileProvider.sCache} staleness never leaks across
 * Robolectric sandboxes sharing the same SDK classloader.
 */
@Implements(FileProvider.class)
public class ShadowCacheFileProvider {

    @Implementation
    public static Uri getUriForFile(Context context, String authority, File file) {
        return Uri.parse("content://" + authority + "/" + file.getName());
    }
}
