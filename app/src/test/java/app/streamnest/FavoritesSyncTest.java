package app.streamnest;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;

public class FavoritesSyncTest {
  private JSONObject row(boolean saved, long time) throws Exception {
    return new JSONObject().put("saved", saved).put("updatedAt", time).put("title",
        new JSONObject().put("imdb", "tt1").put("kind", "shows").put("title", "Example"));
  }

  @Test public void deriveTheSameFavoritesNamespaceAsWindows() throws Exception {
    String pairing = "0000-0000-0000-0000-0000-0000-0000-0000-3747";
    String code = WatchSyncCrypto.favoritesCode(pairing);
    assertEquals("F314-017F-5352-0AE0-2307-204C-2480-F5B1-4E0A", code);
    JSONObject payload = new JSONObject().put("tt1", row(true, 1));
    assertTrue(WatchSyncCrypto.openDocument(code, WatchSyncCrypto.seal(code, payload))
        .getJSONObject("tt1").getBoolean("saved"));
  }

  @Test public void removeOnTieAndKeepAReAdd() throws Exception {
    JSONObject active = new JSONObject().put("tt1", row(true, 10));
    JSONObject removed = new JSONObject().put("tt1", row(false, 10));
    assertFalse(FavoritesSync.merge(active, removed).getJSONObject("tt1").getBoolean("saved"));
    assertFalse(FavoritesSync.merge(removed, active).getJSONObject("tt1").getBoolean("saved"));
    assertTrue(FavoritesSync.merge(removed, new JSONObject().put("tt1", row(true, 11)))
        .getJSONObject("tt1").getBoolean("saved"));
    assertEquals(0, FavoritesSync.merge(new JSONObject().put("tt2", row(true, 2)), new JSONObject()).length());
  }
}
