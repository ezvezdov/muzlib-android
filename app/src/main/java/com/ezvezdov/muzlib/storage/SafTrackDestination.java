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

/**
 * Saves tracks into a folder the user granted through the system folder picker
 * (Storage Access Framework): access to that folder only, no storage permission.
 */
final class SafTrackDestination implements TrackDestination {

    /** muzlib's folder for tracks whose file already exists, as on desktop. */
    private static final String DUPLICATES = "DUPLICATE";

    private final ContentResolver resolver;
    private final Uri tree;

    SafTrackDestination(ContentResolver resolver, Uri tree) {
        this.resolver = resolver;
        this.tree = tree;
    }

    @Override
    public String save(File track, String relativePath) throws IOException {
        String[] parts = relativePath.split("/");
        String name = parts[parts.length - 1];
        String parent = DocumentsContract.getTreeDocumentId(tree);
        if (findChild(directory(parent, parts, parts.length - 1), name) != null) {
            parent = directory(parent, new String[]{DUPLICATES}, 1);
        }
        String folder = directory(parent, parts, parts.length - 1);
        Uri document = DocumentsContract.createDocument(resolver,
                DocumentsContract.buildDocumentUriUsingTree(tree, folder), mimeType(name), name);
        if (document == null) {
            throw new IOException("Can't create " + relativePath);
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

    /** Walks (and creates) the first {@code count} folders of {@code parts} below {@code parentId}. */
    private String directory(String parentId, String[] parts, int count) throws IOException {
        String current = parentId;
        for (int i = 0; i < count; i++) {
            if (parts[i].isEmpty()) {
                continue;
            }
            String child = findChild(current, parts[i]);
            if (child == null) {
                Uri created = DocumentsContract.createDocument(resolver,
                        DocumentsContract.buildDocumentUriUsingTree(tree, current), Document.MIME_TYPE_DIR, parts[i]);
                if (created == null) {
                    throw new IOException("Can't create folder " + parts[i]);
                }
                child = DocumentsContract.getDocumentId(created);
            }
            current = child;
        }
        return current;
    }

    /** The id of the child called {@code name}, or null. */
    private String findChild(String parentId, String name) throws FileNotFoundException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        try (Cursor cursor = resolver.query(children,
                new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor == null) {
                throw new FileNotFoundException("Can't list the music folder");
            }
            while (cursor.moveToNext()) {
                if (name.equals(cursor.getString(1))) {
                    return cursor.getString(0);
                }
            }
        } catch (SecurityException e) {
            throw new FileNotFoundException("Access to the music folder was revoked; choose it again in Settings");
        }
        return null;
    }

    private static String mimeType(String name) {
        int dot = name.lastIndexOf('.');
        String type = dot < 0 ? null
                : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase());
        // Unknown types keep their name exactly; a mismatched type could get an extension appended
        return type != null ? type : "application/octet-stream";
    }
}
