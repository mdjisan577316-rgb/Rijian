package cn.rijian.daily;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

public final class UpdateFile extends ContentProvider {
    public boolean onCreate() {
        return true;
    }
    private File apk(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name == null || !name.matches("release-[a-f0-9]{64}[.]apk") || uri.getPathSegments().size() != 1)
            throw new IllegalArgumentException();
        return new File(getContext().getCacheDir(), name);
    }
    public String getType(Uri uri) {
        apk(uri);
        return "application/vnd.android.package-archive";
    }
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode))
            throw new FileNotFoundException();
        return ParcelFileDescriptor.open(apk(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri u, String[] projection, String s, String[] a, String order) {
        File file = apk(u);
        String[] cols = projection == null ? new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}
                                           : projection;
        MatrixCursor c = new MatrixCursor(cols);
        MatrixCursor.RowBuilder row = c.newRow();
        for (String col : cols)
            row.add(OpenableColumns.DISPLAY_NAME.equals(col)   ? file.getName()
                            : OpenableColumns.SIZE.equals(col) ? file.length()
                                                               : null);
        return c;
    }
    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException();
    }
    public int update(Uri u, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException();
    }
    public int delete(Uri u, String s, String[] a) {
        throw new UnsupportedOperationException();
    }
}
