package com.ezvezdov.muzlib.storage;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;

import com.ezvezdov.muzlib.core.TrackDestination;

import java.io.File;

/**
 * Where the user wants downloaded music: a folder granted through the system folder
 * picker, or the app's own storage. Remembers the choice and its access grant.
 */
public final class LibraryFolder {

    private SafTrackDestination destination;
    private Uri destinationTree;

    private static final String PREFS = "library";
    private static final String CHOSEN = "chosen";
    private static final String TREE = "tree_uri";
    private static final String EXTERNAL_STORAGE = "com.android.externalstorage.documents";

    private final Context context;
    private final File appStorage;
    private final SharedPreferences prefs;

    public LibraryFolder(Context context, File appStorage) {
        this.context = context.getApplicationContext();
        this.appStorage = appStorage;
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** False until the user has chosen (on first launch). */
    public boolean isChosen() {
        return prefs.getBoolean(CHOSEN, false);
    }

    /** The granted folder, or null when music stays in app storage. */
    public Uri tree() {
        String uri = prefs.getString(TREE, null);
        return uri == null ? null : Uri.parse(uri);
    }

    /**
     * Where tracks go now, or null to keep them in the app's storage. The same destination
     * is kept while the folder stays the same, so it remembers the folders it has found.
     */
    public synchronized TrackDestination destination() {
        Uri tree = tree();
        if (tree == null) {
            return null;
        }
        if (destination == null || !tree.equals(destinationTree)) {
            destination = new SafTrackDestination(context.getContentResolver(), tree);
            destinationTree = tree;
        }
        return destination;
    }

    /** Keeps music in app storage: no access needed. */
    public void useAppStorage() {
        releaseOldGrant(null);
        prefs.edit().putBoolean(CHOSEN, true).remove(TREE).apply();
    }

    /** Uses a folder returned by the folder picker, keeping access to it after restarts. */
    public void useFolder(Uri tree) {
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        context.getContentResolver().takePersistableUriPermission(tree, flags);
        releaseOldGrant(tree);
        prefs.edit().putBoolean(CHOSEN, true).putString(TREE, tree.toString()).apply();
    }

    /** Whether access to the chosen folder still holds (the user can revoke it). */
    public boolean hasAccess() {
        Uri tree = tree();
        if (tree == null) {
            return true;
        }
        for (UriPermission permission : context.getContentResolver().getPersistedUriPermissions()) {
            if (permission.getUri().equals(tree) && permission.isWritePermission()) {
                return true;
            }
        }
        return false;
    }

    /** Apps can hold only so many folder grants; give back ones no longer used. */
    private void releaseOldGrant(Uri keep) {
        for (UriPermission permission : context.getContentResolver().getPersistedUriPermissions()) {
            if (!permission.getUri().equals(keep)) {
                context.getContentResolver().releasePersistableUriPermission(permission.getUri(),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            }
        }
    }

    /** A readable location for Settings, like /storage/emulated/0/Music. */
    public String describe() {
        Uri tree = tree();
        if (tree == null) {
            return appStorage.getAbsolutePath();
        }
        File file = toFile(tree);
        return file != null ? file.getAbsolutePath() : tree.toString();
    }

    /** Whether {@code tree} is the shared Music folder. */
    public static boolean isMusicFolder(Uri tree) {
        return tree != null && EXTERNAL_STORAGE.equals(tree.getAuthority())
                && "primary:Music".equals(DocumentsContract.getTreeDocumentId(tree));
    }

    /** Opens the folder picker at the shared Music folder: the phone's ~/Music. */
    public static Uri musicFolderHint() {
        return DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE, "primary:Music");
    }

    /** The path behind a device-storage folder ("primary:Music" → /storage/emulated/0/Music), or null. */
    @SuppressWarnings("deprecation") // only used for display
    static File toFile(Uri tree) {
        if (!EXTERNAL_STORAGE.equals(tree.getAuthority())) {
            return null;
        }
        String id = DocumentsContract.getTreeDocumentId(tree);
        int colon = id.indexOf(':');
        if (colon < 0) {
            return null;
        }
        String volume = id.substring(0, colon);
        String relative = id.substring(colon + 1);
        File root = "primary".equalsIgnoreCase(volume)
                ? Environment.getExternalStorageDirectory() : new File("/storage", volume);
        return relative.isEmpty() ? root : new File(root, relative);
    }
}
