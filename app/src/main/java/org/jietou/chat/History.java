package org.jietou.chat;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

final class History extends SQLiteOpenHelper {
    History(Context context) {
        super(context, "conversations.db", null, 1);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE messages (id INTEGER PRIMARY KEY, peer TEXT NOT NULL, line TEXT NOT NULL)");
        db.execSQL("CREATE INDEX messages_peer ON messages (peer, id)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("Unsupported database version");
    }

    void append(String peer, String line) {
        ContentValues row = new ContentValues();
        row.put("peer", peer);
        row.put("line", line);
        getWritableDatabase().insertOrThrow("messages", null, row);
    }

    String recent(String peer) {
        StringBuilder text = new StringBuilder();
        try (Cursor rows = getReadableDatabase().rawQuery(
                "SELECT line FROM (SELECT id,line FROM messages WHERE peer=? ORDER BY id DESC LIMIT 50) ORDER BY id",
                new String[]{peer})) {
            while (rows.moveToNext()) text.append(rows.getString(0)).append('\n');
        }
        return text.toString();
    }
}
