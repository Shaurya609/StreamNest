package app.streamnest;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

public class PlaybackSettingsActivity extends Activity {

  TextView path, mode;

  protected void onCreate(Bundle state) {
    super.onCreate(state);
    LinearLayout box = new LinearLayout(this);
    box.setPadding(28, 24, 28, 24);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setBackgroundColor(0xff17181b);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(box);
    setContentView(scroll);
    SafeArea.apply(this);
    label(box, "Playback & storage", 25);
    CheckBox diagnostics = new CheckBox(this);
    diagnostics.setText("Share device diagnostics with StreamNest owner");
    diagnostics.setTextColor(Color.WHITE);
    diagnostics.setChecked(Diagnostics.wanted(this));
    diagnostics.setOnCheckedChangeListener((v,on)->{
      Diagnostics.setEnabled(this,on);
    });
    box.addView(diagnostics);
    label(box,"On by default; turn off here at any time. Reports upload after this device joins a sync group. Shares device specifications and technical playback/error events. Includes coarse seek/file-range percentages and data-delivery counters. No titles, absolute watch timestamps, credentials, pairing keys or file paths. The owner can read and export reports. Limited to 250 local events; server reports expire after seven days. Turning off clears local reports and requests server deletion when online.",14);

    CheckBox watching=new CheckBox(this);watching.setText("Share watching activity with dashboard owner");watching.setTextColor(Color.WHITE);watching.setChecked(WatchingActivity.enabled(this));watching.setOnCheckedChangeListener((v,on)->WatchingActivity.setEnabled(this,on));box.addView(watching);
    label(box,"On by default. The dashboard owner can see this device's current title, season/episode and playback state while connected to a sync group. This is separate from encrypted resume history and diagnostic logs. Only the latest report is retained, for up to 24 hours. Turning off stops new reports and requests server deletion. If offline, the last report expires within 24 hours.",14);
    Switch autoNext = new Switch(this);
    autoNext.setText("Play next episode automatically");
    autoNext.setTextColor(Color.WHITE);
    autoNext.setChecked(getSharedPreferences("playback", 0).getBoolean("autoNext", true));
    autoNext.setOnCheckedChangeListener(
        (v, on) -> getSharedPreferences("playback", 0).edit().putBoolean("autoNext", on).apply());
    box.addView(autoNext);
    CheckBox preload = new CheckBox(this);
    preload.setText("Pre-load next episode");preload.setTextColor(Color.WHITE);
    preload.setChecked(EpisodePreload.enabled(this));
    preload.setOnCheckedChangeListener((v,on)->{getSharedPreferences("playback",0).edit().putBoolean("preloadNext",on).apply();if(!on)EpisodePreload.cancel();});
    box.addView(preload);
    label(box,"Starts after the current episode is fully downloaded. Uses additional storage and bandwidth. Previous episode data is removed only after the next video starts playing.",14);
    Switch skip = new Switch(this);
    skip.setText("Show recap, intro and credits skip buttons");
    skip.setTextColor(Color.WHITE);
    skip.setChecked(getSharedPreferences("playback", 0).getBoolean("skipButtons", true));
    skip.setOnCheckedChangeListener(
        (v, on) ->
            getSharedPreferences("playback", 0).edit().putBoolean("skipButtons", on).apply());
    box.addView(skip);
    Switch autoSkip = new Switch(this);
    autoSkip.setText("Automatically skip intros and credits after five seconds");
    autoSkip.setTextColor(Color.WHITE);
    autoSkip.setChecked(getSharedPreferences("playback", 0).getBoolean("autoSkip", true));
    autoSkip.setOnCheckedChangeListener((v, on) ->
        getSharedPreferences("playback", 0).edit().putBoolean("autoSkip", on).apply());
    box.addView(autoSkip);
    label(
        box,
        "Skip buttons use community timestamps from IntroDB, SkipDB (ODbL 1.0 + reciprocity) and AniSkip when available. Coverage"
            + " and release timings vary. Auto-skip can be disabled in these settings; scenes after"
            + " credits are preserved when the timestamps identify them.",
        14);
    path = label(box, "", 15);
    Button folder = button(box, "Change cache folder");
    folder.setOnClickListener(v -> folders());
    Button clearVideo=button(box,"Clear stopped video cache");
    clearVideo.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("Clear video cache?").setMessage("Deletes stopped StreamNest video downloads from recorded cache folders. Watch history, sync groups, subtitles settings and accounts are kept. Active downloads are protected.").setPositiveButton("Clear video cache",(d,w)->{clearVideo.setEnabled(false);StreamService.worker.execute(()->{PlaybackCache.purge(getApplicationContext());runOnUiThread(()->{if(isDestroyed())return;clearVideo.setEnabled(true);refresh();Toast.makeText(this,"Stopped video cache cleared; active or unavailable folders remain protected.",Toast.LENGTH_LONG).show();});});}).setNegativeButton("Cancel",null).show());
    label(
        box,
        "Video cache is cleared when you exit StreamNest. Settings and accounts are kept. New"
            + " playback uses the chosen folder. A removable drive must stay connected during"
            + " playback.",
        14);
    mode = label(box, "", 15);
    button(box, "Low Memory mode")
        .setOnClickListener(
            v ->
                new AlertDialog.Builder(this)
                    .setTitle("Low Memory mode")
                    .setItems(
                        new String[] {"Automatic", "Low Memory mode", "Standard"},
                        (d, n) -> {
                          getSharedPreferences("performance", 0)
                              .edit()
                              .putString("mode", new String[] {"auto", "lite", "standard"}[n])
                              .apply();
                          refresh();
                        })
                    .show());
    label(
        box,
        "Low Memory mode uses smaller posters, fewer workers, fewer peers and shorter read-ahead."
            + " Choose 1080p H.264 for a 1 GB device; 4K or HEVC may exceed its decoder"
            + " capability. Restart playback after changing mode.",
        14);
    button(box, "Done").setOnClickListener(v -> finish());
    refresh();
  }

  TextView label(LinearLayout p, String s, int size) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(size);
    t.setTextColor(Color.WHITE);
    t.setPadding(0, 12, 0, 12);
    p.addView(t);
    return t;
  }

  Button button(LinearLayout p, String s) {
    Button b = new Button(this);
    b.setText(s);
    p.addView(b);
    return b;
  }

  void refresh() {
    File f = CacheLocation.current(this);
    path.setText(
        "Cache folder\n"
            + CacheLocation.description(this)
            + "\nFree space: "
            + android.text.format.Formatter.formatFileSize(this, CacheLocation.freeSpace(f)));
    path.append("\nInternal app storage free: "+android.text.format.Formatter.formatFileSize(this,CacheLocation.freeSpace(getFilesDir()))+"\nUSB video storage still needs free internal space for app records.");
    mode.setText(
        "Low Memory mode: "
            + modeLabel()
            + " · "
            + (DeviceProfile.lite(this) ? "low memory active" : "standard active"));
  }

  String modeLabel() {
    String setting = getSharedPreferences("performance", 0).getString("mode", "auto");
    return setting.equals("auto") ? "Automatic" : setting.equals("lite") ? "On" : "Off";
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (path != null) refresh();
  }

  void folders() {
    startActivity(new Intent(this, CacheFolderActivity.class));
  }
}
