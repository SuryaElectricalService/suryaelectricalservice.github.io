package com.electrician.admin;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.app.DownloadManager;
import androidx.core.content.FileProvider;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;

/**
 * Downloads the new APK with Android's DownloadManager (keeps going when the app is minimised or closed,
 * resumes after network drops, shows a progress notification) and then opens the installer.
 */
@CapacitorPlugin(name = "ApkUpdater")
public class ApkUpdaterPlugin extends Plugin {
  private static final String PREFS = "apk_updater";

  private SharedPreferences prefs() {
    return getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  private DownloadManager dm() {
    return (DownloadManager) getContext().getSystemService(Context.DOWNLOAD_SERVICE);
  }

  private File dir() {
    return getContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
  }

  @PluginMethod
  public void start(PluginCall call) {
    String url = call.getString("url");
    String name = call.getString("name", "update.apk");
    if (url == null || !url.startsWith("https://")) {
      call.reject("Bad download link");
      return;
    }
    try {
      long old = prefs().getLong("id", -1);
      if (old != -1) {
        try { dm().remove(old); } catch (Exception ignored) { }
      }
      File d = dir();
      if (d != null && d.listFiles() != null) {
        for (File f : d.listFiles()) {
          if (f.getName().endsWith(".apk")) { f.delete(); }
        }
      }
      DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
      r.setTitle("Electrician Admin update");
      r.setDescription(name);
      r.setMimeType("application/vnd.android.package-archive");
      r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
      r.setDestinationInExternalFilesDir(getContext(), Environment.DIRECTORY_DOWNLOADS, name);
      long id = dm().enqueue(r);
      prefs().edit().putLong("id", id).putString("name", name).putBoolean("ok", false).apply();
      JSObject o = new JSObject();
      o.put("id", id);
      call.resolve(o);
    } catch (Exception e) {
      call.reject("Could not start the download: " + e.getMessage());
    }
  }

  @PluginMethod
  public void status(PluginCall call) {
    JSObject o = new JSObject();
    String name = prefs().getString("name", null);
    long id = prefs().getLong("id", -1);
    o.put("name", name == null ? "" : name);
    o.put("done", 0);
    o.put("total", 0);
    if (name == null || id == -1) {
      o.put("state", "none");
      call.resolve(o);
      return;
    }
    File f = new File(dir(), name);
    Cursor c = null;
    try {
      c = dm().query(new DownloadManager.Query().setFilterById(id));
      if (c != null && c.moveToFirst()) {
        int st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
        long done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
        long total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
        o.put("done", done);
        o.put("total", total);
        if (st == DownloadManager.STATUS_SUCCESSFUL) {
          if (f.exists()) {
            prefs().edit().putBoolean("ok", true).apply();
            o.put("state", "done");
          } else {
            o.put("state", "none");
          }
        } else if (st == DownloadManager.STATUS_FAILED) {
          o.put("state", "failed");
        } else if (st == DownloadManager.STATUS_PAUSED) {
          o.put("state", "paused");
        } else {
          o.put("state", "running");
        }
      } else {
        // the system forgot the download (for example the user cleared downloads): trust the file only if it finished before
        o.put("state", (prefs().getBoolean("ok", false) && f.exists()) ? "done" : "none");
      }
    } catch (Exception e) {
      o.put("state", (prefs().getBoolean("ok", false) && f.exists()) ? "done" : "none");
    } finally {
      if (c != null) { c.close(); }
    }
    call.resolve(o);
  }

  @PluginMethod
  public void install(PluginCall call) {
    String name = prefs().getString("name", null);
    if (name == null) {
      call.reject("No downloaded update found");
      return;
    }
    File f = new File(dir(), name);
    if (!f.exists()) {
      call.reject("The update file is missing. Please download it again.");
      return;
    }
    try {
      Context ctx = getContext();
      JSObject o = new JSObject();
      if (Build.VERSION.SDK_INT >= 26 && !ctx.getPackageManager().canRequestPackageInstalls()) {
        Intent s = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.getPackageName()));
        s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(s);
        o.put("needsPermission", true);
        call.resolve(o);
        return;
      }
      Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", f);
      Intent i = new Intent(Intent.ACTION_VIEW);
      i.setDataAndType(uri, "application/vnd.android.package-archive");
      i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
      ctx.startActivity(i);
      o.put("needsPermission", false);
      call.resolve(o);
    } catch (Exception e) {
      call.reject("Could not open the installer: " + e.getMessage());
    }
  }
}
