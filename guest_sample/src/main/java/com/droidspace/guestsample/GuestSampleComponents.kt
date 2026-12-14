package com.droidspace.guestsample

import android.app.Application
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.IBinder

class GuestSampleApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences("guest_lifecycle", Context.MODE_PRIVATE)
        val boots = prefs.getInt("app_boot_count", 0) + 1
        prefs.edit()
            .putInt("app_boot_count", boots)
            .putLong("last_boot_ms", System.currentTimeMillis())
            .commit()
    }
}

class GuestNotesDbHelper(context: Context) : SQLiteOpenHelper(context, "guest_notes.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT, body TEXT NOT NULL, created_at INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun insertNote(body: String): Long {
        val values = ContentValues().apply {
            put("body", body)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("notes", null, values)
    }

    fun countNotes(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM notes", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun queryAllCursor(): Cursor =
        readableDatabase.rawQuery("SELECT id, body, created_at FROM notes ORDER BY id DESC", null)
}

class GuestSampleService : Service() {
    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences("guest_lifecycle", Context.MODE_PRIVATE)
        val creates = prefs.getInt("service_create_count", 0) + 1
        prefs.edit().putInt("service_create_count", creates).commit()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences("guest_lifecycle", Context.MODE_PRIVATE)
        val starts = prefs.getInt("service_start_count", 0) + 1
        val payload = intent?.getStringExtra("payload") ?: "default"
        prefs.edit()
            .putInt("service_start_count", starts)
            .putString("service_last_payload", payload)
            .commit()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        val prefs = getSharedPreferences("guest_lifecycle", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("service_stopped", true).commit()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

class GuestSampleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val msg = intent.getStringExtra("ping") ?: "pong"
        val prefs = context.getSharedPreferences("guest_lifecycle", Context.MODE_PRIVATE)
        val count = prefs.getInt("receiver_count", 0) + 1
        prefs.edit()
            .putInt("receiver_count", count)
            .putString("receiver_last_msg", msg)
            .commit()
    }
}

class GuestSampleProvider : ContentProvider() {
    private lateinit var dbHelper: GuestNotesDbHelper

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        dbHelper = GuestNotesDbHelper(ctx)
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor = dbHelper.queryAllCursor()

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.com.droidspace.guestsample.notes"

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        val body = values?.getAsString("body") ?: "provider-entry"
        val rowId = dbHelper.insertNote(body)
        return Uri.withAppendedPath(uri, rowId.toString())
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
