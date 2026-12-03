package app.streamnest;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.*;
import org.json.*;

final class FavoritesSync {
  private static final String RECORDS = "favorites_sync_records_v1";
  static volatile long revision;
  private static final String[] KINDS = {"movies", "shows", "animes"};

  static JSONObject merge(JSONObject current, JSONObject incoming) throws Exception {
    Map<String, JSONObject> rows = new HashMap<>();
    for (JSONObject state : new JSONObject[]{current, incoming}) {
      for (Iterator<String> it = state.keys(); it.hasNext();) {
        String id = it.next();
        JSONObject row = state.optJSONObject(id);
        if (!id.matches("tt[0-9]+") || row == null || !(row.opt("saved") instanceof Boolean)
            || !WatchSyncCrypto.integer(row, "updatedAt") || row.optLong("updatedAt") < 1
            || row.optLong("updatedAt") > System.currentTimeMillis() + 86400000L) continue;
        JSONObject raw = row.optJSONObject("title");
        JSONObject title = raw == null ? null : HomeSync.metadata(raw, raw.optString("kind"));
        if (title == null || !id.equals(title.optString("imdb"))) continue;
        JSONObject old = rows.get(id);
        long time = row.getLong("updatedAt");
        boolean saved = row.getBoolean("saved");
        if (old == null || time > old.getLong("updatedAt")
            || time == old.getLong("updatedAt") && !saved && old.getBoolean("saved"))
          rows.put(id, new JSONObject().put("saved", saved).put("updatedAt", time).put("title", title));
      }
    }
    List<String> ids = new ArrayList<>(rows.keySet());
    ids.sort(Comparator.<String>comparingLong(id -> rows.get(id).optLong("updatedAt")).reversed()
        .thenComparing(Comparator.naturalOrder()));
    JSONObject result = new JSONObject();
    for (String id : ids) result.put(id, rows.get(id));
    return result;
  }

  private static SharedPreferences library(Context context) {
    return context.getSharedPreferences("library", 0);
  }

  private static String key(String kind, String id) {
    return "saved_" + kind + "_" + id;
  }

  private static synchronized JSONObject records(Context context) throws Exception {
    SharedPreferences prefs = library(context);
    JSONObject rows = new JSONObject(prefs.getString(RECORDS, "{}"));
    for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
      if (!entry.getKey().startsWith("saved_") || !(entry.getValue() instanceof String)) continue;
      try {
        JSONObject saved = new JSONObject((String) entry.getValue());
        JSONObject title = HomeSync.metadata(saved.getJSONObject("title"), saved.getString("kind"));
        if (title != null && !rows.has(title.getString("imdb")))
          rows.put(title.getString("imdb"), new JSONObject().put("saved", true).put("updatedAt", 1).put("title", title));
      } catch (JSONException ignored) {}
    }
    return rows;
  }

  static boolean isSaved(Context context, String id) {
    SharedPreferences prefs = library(context);
    for (String kind : KINDS) if (prefs.contains(key(kind, id))) return true;
    return false;
  }

  static synchronized void toggle(Context context, Catalog.Title title) throws Exception {
    SharedPreferences prefs = library(context);
    JSONObject rows = records(context);
    JSONObject old = rows.optJSONObject(title.id);
    String key = key(title.kind, title.id);
    boolean saved = !isSaved(context, title.id);
    SharedPreferences.Editor edit = prefs.edit();
    if (saved) edit.putString(key, new JSONObject().put("kind", title.kind).put("title", title.raw).toString());
    else for (String kind : KINDS) edit.remove(key(kind, title.id));
    JSONObject metadata = HomeSync.metadata(title.raw, title.kind);
    if (metadata != null) {
      rows.put(title.id, new JSONObject().put("saved", saved).put("title", metadata)
          .put("updatedAt", Math.max(System.currentTimeMillis(), old == null ? 1 : old.optLong("updatedAt")+1)));
      edit.putString(RECORDS, rows.toString());
    }
    if (!edit.commit()) throw new IOException("Could not save Favorites");
    revision++;
    WatchSync.request(context, true);
  }

  private static synchronized void apply(Context context, JSONObject incoming) throws Exception {
    SharedPreferences prefs = library(context);
    JSONObject next = merge(records(context), incoming);
    if (next.toString().equals(prefs.getString(RECORDS, "{}"))) return;
    SharedPreferences.Editor edit = prefs.edit().putString(RECORDS, next.toString());
    for (Iterator<String> it = next.keys(); it.hasNext();) {
      String id = it.next();
      JSONObject row = next.getJSONObject(id), title = row.getJSONObject("title");
      String kind = title.getString("kind"), key = key(kind, id);
      if (row.getBoolean("saved")) {
        if (!isSaved(context, id)) edit.putString(key, new JSONObject().put("kind", kind).put("title", title).toString());
      } else {
        for (String category : KINDS) edit.remove(key(category, id));
      }
    }
    if (!edit.commit()) throw new IOException("Could not save synced Favorites");
    revision++;
  }

  static void sync(Context context, String pairing) throws Exception {
    String derived = WatchSyncCrypto.favoritesCode(pairing);
    String endpoint = WatchSync.endpoint(context), auth = WatchSyncCrypto.auth(derived);
    for (int attempt = 0; attempt < 3; attempt++) {
      if (!pairing.equals(WatchSync.code(context))) return;
      JSONObject remote = WatchSync.call(endpoint, "GET", auth, null, 0);
      if (!pairing.equals(WatchSync.code(context))) return;
      JSONObject incoming = remote.isNull("payload") ? new JSONObject()
          : WatchSyncCrypto.openDocument(derived, remote.getJSONObject("payload"));
      JSONObject next = merge(records(context), incoming);
      if (next.length() == 0) return;
      if (next.toString().equals(merge(new JSONObject(), incoming).toString())) {
        apply(context, next);
        return;
      }
      if (next.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 90000)
        throw new IOException("Favorites are too large to sync");
      JSONObject reply = WatchSync.call(endpoint, "PUT", auth,
          WatchSyncCrypto.seal(derived, next), remote.getLong("revision"));
      if (!pairing.equals(WatchSync.code(context))) return;
      if (!reply.optBoolean("conflict")) {
        apply(context, next);
        return;
      }
    }
    throw new IOException("Favorites changed during sync");
  }
}
