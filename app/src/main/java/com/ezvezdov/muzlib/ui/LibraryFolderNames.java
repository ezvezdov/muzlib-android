package com.ezvezdov.muzlib.ui;

import android.net.Uri;
import android.provider.DocumentsContract;

/** Short readable names for picked folders ("primary:Music/Rock" → "Music/Rock"). */
final class LibraryFolderNames {

    private LibraryFolderNames() {
    }

    static String describe(Uri tree) {
        String id = DocumentsContract.getTreeDocumentId(tree);
        int colon = id.indexOf(':');
        if (colon < 0) {
            return id;
        }
        String volume = id.substring(0, colon);
        String path = id.substring(colon + 1);
        String root = "primary".equalsIgnoreCase(volume) ? "Phone" : "SD card";
        return path.isEmpty() ? root : root + " › " + path.replace("/", " › ");
    }
}
