package com.ezvezdov.muzlib.storage;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.webkit.MimeTypeMap;

import com.ezvezdov.muzlib.core.TrackDestination;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Saves tracks into a folder the user granted through the system folder picker
 * (Storage Access Framework): access to that folder only, no storage permission.
 *
 * <p>The storage provider doesn't always list what a folder holds: right after files are
 * written, a listing can come back empty. Trusting that would create a new "Artist (1)"
 * folder for every song (and fail once the provider runs out of unique names). So folders
 * are remembered once found or created, an empty listing is read again before it's
 * believed, a folder or file missing from a listing is also looked up by id (the phone's
 * storage uses paths as ids), and one the provider had to rename on creation (because one
 * with that name exists after all) is removed again.
 */
final class SafTrackDestination implements TrackDestination {

    /** muzlib's folder for tracks whose file already exists, as on desktop. */
    private static final String DUPLICATES = "DUPLICATE";
    /** How often an empty listing is read again, and how long to wait in between. */
    private static final int EMPTY_LISTING_RETRIES = 2;
    private static final long EMPTY_LISTING_WAIT_MS = 250;

    private final ContentResolver resolver;
    private final Uri tree;
    /** Folder document ids by "parent id/name", once found or created. */
    private final Map<String, String> folders = new HashMap<>();

    SafTrackDestination(ContentResolver resolver, Uri tree) {
        this.resolver = resolver;
        this.tree = tree;
    }

    @Override
    public synchronized String save(File track, String relativePath) throws IOException {
        String[] parts = relativePath.split("/");
        String name = parts[parts.length - 1];
        String root = DocumentsContract.getTreeDocumentId(tree);
        String folder = directory(root, parts, parts.length - 1);
        Uri document = folder == null || findChild(folder, name) != null ? null : createFile(folder, name);
        if (document == null) {
            // The file is there already: keep both, the new one under DUPLICATE (as muzlib does)
            String duplicates = directory(directory(root, new String[]{DUPLICATES}, 1), parts, parts.length - 1);
            document = DocumentsContract.createDocument(resolver,
                    DocumentsContract.buildDocumentUriUsingTree(tree, duplicates), mimeType(name), name);
            if (document == null) {
                throw new IOException("Can't create " + relativePath);
            }
        }
        try (InputStream in = new FileInputStream(track);
             OutputStream out = resolver.openOutputStream(document)) {
            if (out == null) {
                throw new IOException("Can't write " + relativePath);
            }
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        } catch (IOException e) {
            // Don't leave half a song behind
            DocumentsContract.deleteDocument(resolver, document);
            throw e;
        }
        return document.toString();
    }

    /**
     * Creates the track's file in {@code folder}; null if a file with that name turns out to
     * exist (the provider renamed the new one), in which case nothing is left behind.
     */
    private Uri createFile(String folder, String name) throws IOException {
        Uri document = DocumentsContract.createDocument(resolver,
                DocumentsContract.buildDocumentUriUsingTree(tree, folder), mimeType(name), name);
        if (document == null) {
            throw new IOException("Can't create " + name);
        }
        if (!name.equals(displayName(document))) {
            DocumentsContract.deleteDocument(resolver, document);
            return null;
        }
        return document;
    }

    /** Walks (and creates) the first {@code count} folders of {@code parts} below {@code parentId}. */
    private String directory(String parentId, String[] parts, int count) throws IOException {
        String current = parentId;
        for (int i = 0; i < count; i++) {
            if (!parts[i].isEmpty()) {
                current = folder(current, parts[i]);
            }
        }
        return current;
    }

    /** The folder called {@code name} in {@code parentId}, created if it doesn't exist. */
    private String folder(String parentId, String name) throws IOException {
        String key = parentId + "/" + name;
        String known = folders.get(key);
        if (known != null) {
            return known;
        }
        String id = findChild(parentId, name);
        if (id == null) {
            Uri created = DocumentsContract.createDocument(resolver,
                    DocumentsContract.buildDocumentUriUsingTree(tree, parentId), Document.MIME_TYPE_DIR, name);
            if (created == null) {
                throw new IOException("Can't create folder " + name);
            }
            String createdName = displayName(created);
            if (name.equals(createdName)) {
                id = DocumentsContract.getDocumentId(created);
            } else {
                // Renamed ("Artist (1)"): the folder exists but wasn't listed. Use that one.
                String createdId = DocumentsContract.getDocumentId(created);
                DocumentsContract.deleteDocument(resolver, created);
                id = findChild(parentId, name);
                if (id == null) {
                    id = sibling(createdId, createdName, name);
                }
                if (id == null) {
                    throw new IOException("The music folder can't be read right now; try again later");
                }
            }
        }
        folders.put(key, id);
        return id;
    }

    /**
     * The id of the existing document called {@code name} next to the renamed one, if the
     * provider's ids are paths (as for the phone's storage: "primary:Music/Artist (1)"), checked
     * by asking for its name; null otherwise.
     */
    private String sibling(String renamedId, String renamedName, String name) {
        if (renamedName == null || !renamedId.endsWith(renamedName)) {
            return null;
        }
        String candidate = renamedId.substring(0, renamedId.length() - renamedName.length()) + name;
        return name.equals(displayName(DocumentsContract.buildDocumentUriUsingTree(tree, candidate))) ? candidate : null;
    }

    /**
     * The id of the child called {@code name}, or null. When the listing doesn't show it, the
     * child is also looked up by id where ids are paths (the phone's storage); an empty listing
     * is read again before it's believed.
     */
    private String findChild(String parentId, String name) throws FileNotFoundException {
        for (int attempt = 0; ; attempt++) {
            Listing listing = list(parentId, name);
            if (listing.match != null) {
                return listing.match;
            }
            String byPath = byPath(parentId, name);
            if (byPath != null) {
                return byPath;
            }
            if (listing.count > 0 || attempt >= EMPTY_LISTING_RETRIES) {
                return null;
            }
            try {
                Thread.sleep(EMPTY_LISTING_WAIT_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    /**
     * The child's id if the provider's ids are paths ("primary:Music" + "/Artist") and that
     * document exists with exactly this name; null otherwise.
     */
    private String byPath(String parentId, String name) {
        String candidate = parentId.endsWith(":") ? parentId + name : parentId + "/" + name;
        return name.equals(displayName(DocumentsContract.buildDocumentUriUsingTree(tree, candidate))) ? candidate : null;
    }

    /** How many children a listing had, and the id of the one called the given name (or null). */
    private record Listing(int count, String match) {
    }

    private Listing list(String parentId, String name) throws FileNotFoundException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        try (Cursor cursor = resolver.query(children,
                new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor == null) {
                throw new FileNotFoundException("Can't list the music folder");
            }
            while (cursor.moveToNext()) {
                if (name.equals(cursor.getString(1))) {
                    return new Listing(cursor.getCount(), cursor.getString(0));
                }
            }
            return new Listing(cursor.getCount(), null);
        } catch (SecurityException e) {
            throw new FileNotFoundException("Access to the music folder was revoked; choose it again in Settings");
        }
    }

    /** The name the provider gave a document (it may differ from the one asked for). */
    private String displayName(Uri document) {
        try (Cursor cursor = resolver.query(document, new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            return cursor != null && cursor.moveToFirst() ? cursor.getString(0) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String mimeType(String name) {
        int dot = name.lastIndexOf('.');
        String type = dot < 0 ? null
                : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
        // Unknown types keep their name exactly; a mismatched type could get an extension appended
        return type != null ? type : "application/octet-stream";
    }
}
