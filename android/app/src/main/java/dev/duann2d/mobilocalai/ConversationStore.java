package dev.duann2d.mobilocalai;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.List;

/** Private local transcripts; no network or export. All operations run on the Activity thread. */
final class ConversationStore extends SQLiteOpenHelper {
    static final class Chat {
        final long id;
        final String title;
        Chat(long id,String title) { this.id=id; this.title=title; }
    }
    ConversationStore(Context context) { super(context,"conversations.db",null,1); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE chats (id INTEGER PRIMARY KEY, title TEXT NOT NULL, opened_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE turns (id INTEGER PRIMARY KEY, chat_id INTEGER NOT NULL REFERENCES chats(id) ON DELETE CASCADE, user_text TEXT NOT NULL, assistant_text TEXT NOT NULL)");
        db.execSQL("CREATE INDEX turns_chat ON turns(chat_id,id)");
    }
    @Override public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion) {
        throw new IllegalStateException("Unsupported conversation database upgrade");
    }
    long createChat() {
        ContentValues values=new ContentValues();
        values.put("title","New chat"); values.put("opened_at",System.currentTimeMillis());
        return getWritableDatabase().insertOrThrow("chats",null,values);
    }
    long activeChat() {
        List<Chat> chats=listChats();
        return chats.isEmpty()?createChat():chats.get(0).id;
    }
    List<Chat> listChats() {
        ArrayList<Chat> result=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT id,title FROM chats ORDER BY opened_at DESC,id DESC",null)) {
            while(c.moveToNext())result.add(new Chat(c.getLong(0),c.getString(1)));
        }
        return result;
    }
    void openChat(long id) {
        ContentValues values=new ContentValues(); values.put("opened_at",System.currentTimeMillis());
        getWritableDatabase().update("chats",values,"id=?",new String[]{Long.toString(id)});
    }
    ArrayList<PromptFormatter.Turn> turns(long id) {
        ArrayList<PromptFormatter.Turn> result=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery(
                "SELECT user_text,assistant_text FROM turns WHERE chat_id=? ORDER BY id",
                new String[]{Long.toString(id)})) {
            while(c.moveToNext())result.add(new PromptFormatter.Turn(c.getString(0),c.getString(1)));
        }
        return result;
    }
    void append(long chat,PromptFormatter.Turn turn,boolean first) {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues values=new ContentValues(); values.put("chat_id",chat);
            values.put("user_text",turn.user); values.put("assistant_text",turn.assistant);
            db.insertOrThrow("turns",null,values);
            if(first) {
                String title=turn.user.replaceAll("\\s+"," ").trim();
                int length=title.codePointCount(0,title.length());
                if(length>60)title=title.substring(0,title.offsetByCodePoints(0,60))+"…";
                ContentValues header=new ContentValues(); header.put("title",title);
                db.update("chats",header,"id=?",new String[]{Long.toString(chat)});
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    void clearAll() {
        // secure_delete overwrites deleted SQLite records (not a guarantee of physical flash erasure).
        SQLiteDatabase db=getWritableDatabase();
        db.execSQL("PRAGMA secure_delete=ON");
        db.delete("chats",null,null);
    }
}
