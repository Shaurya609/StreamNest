package app.streamnest;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.videolan.libvlc.*;
import org.videolan.libvlc.util.VLCVideoLayout;

public class PlayerActivity extends Activity {
  final EpisodeCompletion completionTail=new EpisodeCompletion();
  LibVLC vlc;
  MediaPlayer player;
  VLCVideoLayout video;
  TextView status, time, playingTitle, audioStatus;
  org.json.JSONObject episodeQueue;
  List<org.json.JSONObject> episodeRows = new ArrayList<>();
  ImageButton previousEpisode, nextEpisode;
  Button skipSegment;
  SkipButtonBackground skipBackground;
  String skipKey = "";
  long skipRemaining = 5000, skipClock;
  long pendingSeek = -1;
  private static final String RESUME_UNAVAILABLE = "Could not reach your saved position. Your progress is preserved until you seek.";
  long pendingResume = -1, resumeRetryAt;
  int resumeSeekAttempts;
  boolean skipCancelled, skipAutoEnabled;
  TorrentEngine cacheCommitted;
  List<SkipSegments.Segment> segments = new ArrayList<>();
  SkipSegments.Segment activeSegment;
  boolean changingEpisode, endedHandled, pendingAuto, skipRequested;
  final PlaybackStall playbackStall=new PlaybackStall();
  int playbackVersion;
  int automaticTracksVersion=-1,manualAudioVersion=-1,manualSubtitleVersion=-1;
  long lastPosition, lastLength, lastProgressSave;
  long savedPlaybackPosition = -1;
  String savedPlaybackIdentity = "";
  final java.util.concurrent.ExecutorService episodeWorker =
      java.util.concurrent.Executors.newSingleThreadExecutor();
  SeekBar seek;
  Handler ui = new Handler(Looper.getMainLooper());
  boolean opened, dragging;
  boolean viewsAttached, resumeOnReturn;
  FrameLayout root;
  View topControls, bottomControls;
  boolean controlsVisible = true;
  final Runnable hideControls =
      () -> {
        if (player != null && player.isPlaying() && !dragging && hasWindowFocus())
          setControlsVisible(false);
      };
  String source, key, episodeMessage;
  ImageButton pause;
  TextView subtitleStatus;
  final java.util.concurrent.ExecutorService subtitleWorker =
      java.util.concurrent.Executors.newSingleThreadExecutor();
  int subtitleChoice;
  final SubtitleSearchState subtitleSearch = new SubtitleSearchState();
  List<Catalog.Source> alternatives = new ArrayList<>();
  int attempt;
  long attemptStarted, resumeAfterSwitch, lastProgressAt, lastReceived;
  boolean mediaSet, playedVideo, sourceFailed, userPaused, startupExhausted;
  int startupRetries;
  long mediaOpenedAt, startupPosition;
  boolean softwareDecoder;
  int videoOutputs;
  boolean diagnosticBuffering;
  long diagnosticSampleAt,watchingActivityAt;
  int diagnosticAudioOnlyVersion=-1;
  float diagnosticBufferPercent;
  ImageButton nextSource;

  public void onCreate(Bundle state) {
    super.onCreate(state);
    Diagnostics.install(this);Diagnostics.event("player.open");WatchingActivity.begin(this);
    if (DeviceProfile.lite(this)) {
      HomeLibrary.clear();
      SeriesIndex.trimForPlayback();
    }
    setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    source = getIntent().getStringExtra("source");
    if (source == null) {
      finish();
      return;
    }
    key = positionKey();
    WatchSync.request(this, true);
    alternatives = AlternateEpisodes.decode(getIntent().getStringExtra("alternatives"));
    attemptStarted = SystemClock.elapsedRealtime();
    lastProgressAt = attemptStarted;
    lastReceived = 0;
    root = new FrameLayout(this);
    root.setBackgroundColor(android.graphics.Color.BLACK);
    setContentView(root);
    immersive();
    video = new VLCVideoLayout(this);
    root.addView(video, new FrameLayout.LayoutParams(-1, -1));
    video.setFocusableInTouchMode(true);
    video.setOnClickListener(v -> setControlsVisible(!controlsVisible));
    LinearLayout top = new LinearLayout(this);
    top.setPadding(16, 12, 16, 12);
    top.setBackgroundColor(0xb3080c14);
    topControls = top;
    root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
    LinearLayout bottom = new LinearLayout(this);
    bottom.setOrientation(LinearLayout.VERTICAL);
    bottom.setPadding(12, 8, 12, 8);
    bottom.setBackgroundColor(0xc0080c14);
    bottomControls = bottom;
    root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    TextView title = new TextView(this);
    playingTitle = title;
    title.setText(getIntent().getStringExtra("title"));
    title.setTextColor(-1);
    title.setTextSize(16);
    title.setSingleLine(true);
    title.setEllipsize(android.text.TextUtils.TruncateAt.END);
    top.addView(title);
    status = new TextView(this);
    status.setTextColor(0xffa8b5cb);
    status.setText("Starting…");
    bottom.addView(status);
    time = new TextView(this);
    time.setTextColor(-1);
    bottom.addView(time);
    subtitleStatus = new TextView(this);
    subtitleStatus.setTextColor(0xff8fc8ff);
    bottom.addView(subtitleStatus);
    audioStatus=new TextView(this);audioStatus.setTextColor(0xffffd68a);audioStatus.setVisibility(View.GONE);audioStatus.setFocusable(true);audioStatus.setOnClickListener(v->audioMenu());bottom.addView(audioStatus);
    seek = new SeekBar(this);
    seek.setMax(10000);
    bottom.addView(seek);
    LinearLayout buttons = new LinearLayout(this);
    bottom.addView(buttons);
    previousEpisode =
        button(
            R.drawable.ic_previous_episode,
            "Previous episode",
            buttons,
            () -> changeEpisode(-1, false));
    previousEpisode.setVisibility(View.GONE);
    button(
        R.drawable.ic_rewind,
        "Back 10 seconds",
        buttons,
        () -> {
          if (player != null) seekTo(Math.max(0, player.getTime() - 10000));
        });
    pause =
        button(
            R.drawable.ic_pause,
            "Pause",
            buttons,
            () -> {
              // Buffering/opening may report not-playing: follow the user's intent instead.
              if (!userPaused) {
                userPaused = true;
                if (mediaSet) player.pause();
                pause.setImageResource(R.drawable.ic_play);
                pause.setContentDescription("Play");
              } else {
                userPaused = false;
                if (mediaSet) player.play();
                pause.setImageResource(R.drawable.ic_pause);
                pause.setContentDescription("Pause");
              }
            });
    button(
        R.drawable.ic_forward,
        "Forward 10 seconds",
        buttons,
        () -> {
          if (player != null)
            seekTo(Math.min(player.getLength(), player.getTime() + 10000));
        });
    nextEpisode =
        button(R.drawable.ic_next_episode, "Next episode", buttons, () -> changeEpisode(1, false));
    nextEpisode.setVisibility(View.GONE);
    skipSegment = new Button(this);
    skipSegment.setText("Skip Intro");
    skipSegment.setTextColor(-1);
    skipSegment.setAllCaps(false);
    skipSegment.setMinWidth((int)(200*getResources().getDisplayMetrics().density));
    skipSegment.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_skip_segment,0,0,0);
    skipSegment.setCompoundDrawablePadding((int)(8*getResources().getDisplayMetrics().density));
    skipSegment.setPadding((int)(16*getResources().getDisplayMetrics().density),8,
        (int)(16*getResources().getDisplayMetrics().density),14);
    skipBackground = new SkipButtonBackground(getResources().getDisplayMetrics().density);
    skipSegment.setBackground(skipBackground);
    int skipSize = (int) (56 * getResources().getDisplayMetrics().density);
    FrameLayout.LayoutParams skipParams =
        new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, skipSize, Gravity.RIGHT | Gravity.CENTER_VERTICAL);
    skipParams.rightMargin = 24;
    root.addView(skipSegment, skipParams);
    skipSegment.setVisibility(View.GONE);

    skipSegment.setOnClickListener(
        v -> {
          if (activeSegment != null) {
            seekTo(activeSegment.end,activeSegment.type.equals("intro")?"intro":"credits");
            updateSegment(activeSegment.end);
          }
          setControlsVisible(true);
        });
    button(R.drawable.ic_audio, "Audio tracks", buttons, this::audioMenu);
    button(R.drawable.ic_subtitles, "Subtitles", buttons, this::subtitleMenu);
    nextSource =
        button(R.drawable.ic_retry, "Try another source", buttons, () -> switchSource(false));
    button(R.drawable.ic_stop, "Stop", buttons, this::finish);
    SubtitleFonts.configure(this);
    vlc =
        new LibVLC(
            this,
            new ArrayList<>(
                Arrays.asList(
                    "--network-caching=" + (DeviceProfile.lite(this) ? 1000 : 2000),
                    "--http-reconnect")));
    player = new MediaPlayer(vlc);
    player.attachViews(video, null, true, true);
    viewsAttached = true;
    player.setEventListener(
        e -> {
          if (e.type == MediaPlayer.Event.Opening
              || e.type == MediaPlayer.Event.Playing
              || e.type == MediaPlayer.Event.EncounteredError)
            android.util.Log.d("StreamNest", "VLC event " + e.type);
          if (e.type == MediaPlayer.Event.Buffering) {
            diagnosticBufferPercent=e.getBuffering();
            boolean waiting=e.getBuffering()<100;
            if(waiting&&!diagnosticBuffering)Diagnostics.event("player.buffering");
            diagnosticBuffering=waiting;
          }
          if (e.type == MediaPlayer.Event.Playing && userPaused) { player.pause(); return; }
          if (e.type == MediaPlayer.Event.Playing) Diagnostics.event("player.resumed");
          if (e.type == MediaPlayer.Event.Paused) {Diagnostics.event("player.paused");WatchingActivity.report(this,"paused");}

          if (e.type == MediaPlayer.Event.EncounteredError) Diagnostics.event("player.error");
          if(e.type==MediaPlayer.Event.ESAdded){automaticTracksVersion=-1;if(opened)prepareTracks();}
          if (e.type == MediaPlayer.Event.Vout) { videoOutputs = e.getVoutCount();  }
          if (e.type == MediaPlayer.Event.EncounteredError) {
            if (mediaSet) sourceFailed = true;
            setControlsVisible(true);
            status.setText("Playback failed. Stop and retry, or choose another source.");
          }
          if (e.type == MediaPlayer.Event.EndReached && mediaSet && playedVideo && !endedHandled) {
            Diagnostics.event("player.ended");WatchingActivity.report(this,"stopped");
            episodeEnded();
          }
          if (e.type == MediaPlayer.Event.TimeChanged && pendingResume >= 0
              && resumeSeekAttempts > 0 && Math.abs(player.getTime() - pendingResume) < 2000) {
            clearPendingResume();
            persistProgress(false);
          }
          if (e.type == MediaPlayer.Event.TimeChanged && pendingSeek >= 0
              && Math.abs(player.getTime() - pendingSeek) < 2000) {
            pendingSeek = -1;
            persistProgress(false);
            WatchSync.request(this, true);
          }
          if (e.type == MediaPlayer.Event.Playing) scheduleHide();
          if (e.type == MediaPlayer.Event.Paused) { persistProgress(false); WatchSync.request(this, true); }
          if (e.type == MediaPlayer.Event.Paused || e.type == MediaPlayer.Event.EndReached)
            setControlsVisible(true);
          if (e.type == MediaPlayer.Event.Playing && !opened) {
            opened = true;
            if (getIntent().hasExtra("subtitlesEnabled")
                && !getIntent().getBooleanExtra("subtitlesEnabled", true)) player.setSpuTrack(-1);
            long p =
                resumeAfterSwitch > 0
                    ? resumeAfterSwitch
                    : getIntent().getBooleanExtra("startFromBeginning", false)
                        ? 0
                        : WatchProgress.read(
                            this,
                            WatchProgress.identity(getIntent(), key),
                            getPreferences(0).getLong(key, 0));
            startupPosition = p;
            pendingResume = p > 0 ? p : -1;
            resumeSeekAttempts = 0;
            resumeRetryAt = SystemClock.elapsedRealtime() + 8000;
            tryResumeSeek(SystemClock.elapsedRealtime());
            getIntent().putExtra("startFromBeginning", false);
            prepareTracks();
          }
        });
    seek.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onStartTrackingTouch(SeekBar b) {
            dragging = true;
            ui.removeCallbacks(hideControls);
          }

          public void onStopTrackingTouch(SeekBar b) {
            if (player.getLength() > 0)
              seekTo(player.getLength() * b.getProgress() / 10000);
            dragging = false;
            scheduleHide();
          }

          public void onProgressChanged(SeekBar b, int p, boolean user) {}
        });
    loadEpisodeQueue();
    // Finish view attachment before starting Android's foreground-service deadline.
    ui.post(()->{if(!isFinishing()&&!isDestroyed())startStream();});
    ui.post(tick);
  }

  boolean hasRenderedVideo() {
    org.videolan.libvlc.interfaces.IMedia media=player==null?null:player.getMedia();
    try {
      org.videolan.libvlc.interfaces.IMedia.Stats stats=media==null?null:media.getStats();
      return stats!=null&&stats.displayedPictures>0;
    }catch(Exception stopped){return false;}
    finally {if(media!=null)media.release();}
  }

  void recordSeek(long position,String kind){TorrentEngine e=StreamService.engine;if(e!=null){e.diagnosticSeekKind=kind;e.diagnosticSeekPercent=RangeTrace.percent(position,Math.max(lastLength,player.getLength()));}}
  void seekTo(long position) {seekTo(position,"manual");}
  void seekTo(long position,String kind) {
    if (player == null) return;
    if (position < Math.max(lastLength, player.getLength()) - 10000) {
      endedHandled = false;
      pendingAuto = false;
    }
    clearPendingResume();
    recordSeek(position,kind);
    pendingSeek = position;
    player.setTime(position);
  }

  void clearPendingResume() {
    pendingResume = -1;
    if (RESUME_UNAVAILABLE.equals(episodeMessage)) episodeMessage = null;
  }

  void tryResumeSeek(long now) {
    if (pendingResume < 0 || (resumeSeekAttempts > 0 && now < resumeRetryAt)) return;
    if (resumeSeekAttempts >= 3 || (!player.isSeekable() && now >= resumeRetryAt)) {
      episodeMessage = RESUME_UNAVAILABLE;
      return;
    }
    if (!player.isSeekable()) return;
    recordSeek(pendingResume, "resume");
    resumeSeekAttempts++;
    resumeRetryAt = now + 2500;
    player.setTime(pendingResume);
  }

  void persistProgress(boolean completed) {
    if (player == null || pendingResume >= 0 || !playedVideo || !completed && endedHandled) return;
    long duration = Math.max(lastLength, player.getLength()),
        position = completed ? duration : player.getTime();
    if (duration <= 0 || position < 0) return;
    String identity = WatchProgress.identity(getIntent(), key);
    if (!completed
        && identity.equals(savedPlaybackIdentity)
        && Math.abs(position - savedPlaybackPosition) < 1000) return;
    savedPlaybackIdentity = identity;
    savedPlaybackPosition = position;
    WatchProgress.save(this, identity, position, duration);
    WatchSync.request(this, true);
  }

  String positionKey() {
    String identity = getIntent().getStringExtra("episodeIdentity");
    return "position_" + source + (identity == null || identity.isEmpty() ? "" : "|" + identity);
  }

  void loadEpisodeQueue() {
    String token = getIntent().getStringExtra("episodeQueue");
    if (token == null) return;
    episodeWorker.execute(
        () -> {
          try {
            org.json.JSONObject doc = EpisodeQueue.read(this, token);
            List<org.json.JSONObject> rows = EpisodeQueue.rows(doc);
            ui.post(
                () -> {
                  if (isDestroyed()) return;
                  episodeQueue = doc;
                  episodeRows = rows;
                  updateEpisodeButtons();
                });
          } catch (Exception ignored) {
          }
        });
  }

  org.json.JSONObject neighbour(int direction) {
    return EpisodePlayback.neighbour(
        episodeRows,
        getIntent().getIntExtra("season", 0),
        getIntent().getIntExtra("episode", 0),
        direction);
  }

  void updateEpisodeButtons() {
    boolean episodic = episodeQueue != null;
    for (ImageButton b : new ImageButton[] {previousEpisode, nextEpisode})
      b.setVisibility(episodic ? View.VISIBLE : View.GONE);
    previousEpisode.setEnabled(!changingEpisode && neighbour(-1) != null);
    nextEpisode.setEnabled(!changingEpisode && neighbour(1) != null);
    previousEpisode.setAlpha(previousEpisode.isEnabled() ? 1f : 0.35f);
    nextEpisode.setAlpha(nextEpisode.isEnabled() ? 1f : 0.35f);
  }

  void episodeEnded() {
    long len = Math.max(lastLength, player.getLength()),
        position = Math.max(lastPosition, player.getTime());
    if (endedHandled || !EpisodePlayback.completed(position, len, playedVideo, userPaused)) return;
    endedHandled = true;
    persistProgress(true);
    getPreferences(0).edit().remove(key).apply();
    if (getSharedPreferences("playback", 0).getBoolean("autoNext", true)
        && episodeQueue != null
        && neighbour(1) != null) pendingAuto = true;
  }

  void changeEpisode(int direction, boolean automatic) {
    if (changingEpisode || isFinishing()) return;
    org.json.JSONObject row = neighbour(direction);
    if (row == null) return;
    changingEpisode = true;
    pendingAuto = false;
    updateEpisodeButtons();
    setControlsVisible(true);
    episodeMessage = "Finding " + (direction > 0 ? "next" : "previous") + " episode…";
    status.setText(episodeMessage);
    final int version = playbackVersion;
    episodeWorker.execute(
        () -> {
          try {
            List<Catalog.Source> prepared=EpisodePreload.choices(episodeQueue.optString("imdb")+":"+EpisodeLibrary.key(row));
            List<Catalog.Source> choices = prepared!=null?prepared:
                EpisodeQueue.resolve(episodeQueue, row, DeviceProfile.lite(this));
            ui.post(
                () -> {
                  if (isDestroyed() || version != playbackVersion) return;
                  getPreferences(0)
                      .edit()
                      .putLong(key, endedHandled ? 0 : Math.max(0, player.getTime()))
                      .apply();
                  ++playbackVersion;
                  player.stop();
                  Catalog.Source best = choices.get(0);
                  source = best.url;
                  key =
                      "position_"
                          + source
                          + "|"
                          + episodeQueue.optString("imdb")
                          + ":"
                          + EpisodeLibrary.key(row);
                  getIntent()
                      .putExtra("source", source)
                      .putExtra("alternatives", AlternateEpisodes.encode(choices))
                      .putExtra("fileIndex", best.fileIndex)
                      .putExtra("filename", best.filename)
                      .putExtra("season", row.optInt("season"))
                      .putExtra("episode", row.optInt("episode"))
                      .putExtra("absolute", row.optInt("absolute"))
                      .putExtra(
                          "episodeIdentity",
                          episodeQueue.optString("imdb") + ":" + EpisodeLibrary.key(row))
                      .putExtra("embeddedFirst", row.optBoolean("liveRelease"))
                      .putExtra("startFromBeginning", true);
                  String title =
                      episodeQueue.optString("title")
                          + " · S"
                          + row.optInt("season")
                          + " E"
                          + row.optInt("episode");
                  getIntent().putExtra("title", title);
                  WatchingActivity.report(this,"starting");watchingActivityAt=0;
                  playingTitle.setText(title);
                  getSharedPreferences("library", 0)
                      .edit()
                      .putString(
                          "episode_" + episodeQueue.optString("imdb"), EpisodeLibrary.key(row))
                      .apply();
                  alternatives = choices;
                  attempt = 0;
                  resumeAfterSwitch = 0;
                  lastPosition = 0;
                  lastLength = 0;
                  opened = false;
                  mediaSet = false;
                  startupRetries = 0;
                  videoOutputs = 0;
                  softwareDecoder = false;
                  playedVideo = false;
                  completionTail.reset();
                  sourceFailed = false; startupExhausted=false;
                  userPaused = false;
                  resumeOnReturn = false;
                  endedHandled = false;
                  pendingAuto = false;
                  skipRequested = false;
                  pendingSeek = -1;
                  subtitleSearch.reset();
                  segments = new ArrayList<>();
                  activeSegment = null;
                  skipSegment.setVisibility(View.GONE);
                  attemptStarted = lastProgressAt = SystemClock.elapsedRealtime();
                  lastReceived = 0;
                  changingEpisode = false;
                  episodeMessage = null;
                  pause.setImageResource(R.drawable.ic_pause);
                  pause.setContentDescription("Pause");
                  subtitleStatus.setText("");
                  time.setText("");
                  seek.setProgress(0);
                  updateEpisodeButtons();
                  startStream();
                });
          } catch (Exception error) {
            ui.post(
                () -> {
                  if (isDestroyed() || version != playbackVersion) return;
                  changingEpisode = false;
                  updateEpisodeButtons();
                  episodeMessage = error.getMessage();
                  status.setText(episodeMessage);
                  if (!automatic)
                    Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
                });
          }
        });
  }

  void requestSegments(long length) {
    if (skipRequested
        || length <= 0
        || episodeQueue == null
        || !getSharedPreferences("playback", 0).getBoolean("skipButtons", true)) return;
    skipRequested = true;
    int version = playbackVersion;
    String imdb = getIntent().getStringExtra("imdb");
    int season = getIntent().getIntExtra("season", 0),
        episode = getIntent().getIntExtra("episode", 0),
        mal =
            episodeRows.stream()
                .filter(e -> e.optInt("season") == season && e.optInt("episode") == episode)
                .mapToInt(e -> e.optInt("skipMalId"))
                .findFirst()
                .orElse(0);
    episodeWorker.execute(
        () -> {
          List<SkipSegments.Segment> found =
              SkipSegments.load(imdb == null ? "" : imdb, season, episode, mal, length);
          ui.post(
              () -> {
                if (!isDestroyed() && version == playbackVersion) segments = found;
              });
        });
  }

  void updateSegment(long position) {
    activeSegment = SkipSegments.active(segments, position);
    String current = activeSegment == null ? "" :
        activeSegment.type + ":" + activeSegment.start + ":" + activeSegment.end;
    long now = SystemClock.elapsedRealtime();
    boolean changed = !current.equals(skipKey);
    if (changed) {
      skipKey = current;
      skipRemaining = 5000;
      skipClock = now;
      skipCancelled = false;
    }
    boolean visible = activeSegment != null && !changingEpisode;
    boolean enabled = getSharedPreferences("playback", 0).getBoolean("autoSkip", true);
    if (enabled && !skipAutoEnabled) {
      skipRemaining = 5000;
      skipClock = now;
      skipCancelled = false;
      changed = true;
    }
    skipAutoEnabled = enabled;
    boolean auto = enabled && !skipCancelled && pendingResume < 0;
    boolean running = player != null && player.isPlaying() && viewsAttached && hasWindowFocus() && !dragging;
    if (visible && auto && running)
      skipRemaining -= Math.min(1000, Math.max(0, now - (skipClock == 0 ? now : skipClock)));
    skipClock = now;
    skipSegment.setVisibility(visible ? View.VISIBLE : View.GONE);
    if (visible && auto && !running) skipBackground.freeze(changed);
    else skipBackground.progress((5000-skipRemaining+(running ? 500 : 0))/5000f,visible && auto,changed);
    if (visible) {
      String label = activeSegment.type.equals("recap") ? "Skip Recap"
          : activeSegment.type.equals("intro") ? "Skip Intro" : "Skip Credits";
      skipSegment.setText(label + (auto ? "  " + Math.max(1, (skipRemaining + 999) / 1000) + "s" : ""));
      skipSegment.setContentDescription(label);
      if (auto && skipRemaining <= 0) {
        skipCancelled = true;
        seekTo(activeSegment.end,activeSegment.type.equals("intro")?"intro":"credits");
      }
    }
  }

  void startStream() {
    Diagnostics.attemptId=java.util.UUID.randomUUID().toString();
    Diagnostics.event("source.changed","attempt",attempt+1);
    double fraction=0;try{org.json.JSONObject row=WatchProgress.record(this,WatchProgress.identity(getIntent(),key));long p=resumeAfterSwitch>0?resumeAfterSwitch:getIntent().getBooleanExtra("startFromBeginning",false)?0:WatchProgress.read(this,WatchProgress.identity(getIntent(),key),0);if(row!=null&&row.optLong("durationMs")>0)fraction=(double)p/row.optLong("durationMs");}catch(Exception ignored){}
    startForegroundService(
        new Intent(this, StreamService.class).putExtra("attemptId",Diagnostics.attemptId).putExtra("resumeFraction",fraction)
            .putExtra("source", source)
            .putExtra("episodeIdentity", getIntent().getStringExtra("episodeIdentity"))
            .putExtra("originalLanguage",getIntent().getStringExtra("originalLanguage")).putExtra("activityTitle",getIntent().getStringExtra("activityTitle")).putExtra("activityKind",getIntent().getStringExtra("activityKind"))
            .putExtra("fileIndex", getIntent().getIntExtra("fileIndex", -1))
            .putExtra("filename", getIntent().getStringExtra("filename"))
            .putExtra("season", getIntent().getIntExtra("season", 0))
            .putExtra("episode", getIntent().getIntExtra("episode", 0))
            .putExtra("absolute", getIntent().getIntExtra("absolute", 0))
            .putExtra(
                "catalogSource",
                getIntent().getStringExtra("imdb") != null
                    && getIntent().getStringExtra("imdb").matches("tt[0-9]+")));
  }

  private static final String WORKER_STOP_MESSAGE =
      "The previous download worker did not stop. Go back and retry once. If this repeats, restart StreamNest.";

  void showSourceOptions() {
    AlertDialog sources = new AlertDialog.Builder(this)
        .setTitle("No more sources at this quality")
        .setMessage("Go back to the title to choose a different quality if available.")
        .setPositiveButton("Go back", (dialog, which) -> finish())
        .setNegativeButton("Stay in player", null)
        .create();
    sources.setOnDismissListener(dialog -> scheduleHide());
    sources.show();
  }

  void switchSource(boolean automatic) {
    if (RemoteTorrentEngine.shutdownUnconfirmed()) {
      if (!automatic) Toast.makeText(this, WORKER_STOP_MESSAGE, Toast.LENGTH_LONG).show();
      return;
    }
    TorrentEngine starting=StreamService.engine;
    if(starting!=null&&starting.storageFailure){if(!automatic)Toast.makeText(this,"Resolve the storage problem in Playback & storage before retrying.",Toast.LENGTH_LONG).show();return;}
    if(StreamService.startupBlocked()||starting!=null&&!(starting instanceof RemoteTorrentEngine)&&starting.startup.active){if(!automatic)Toast.makeText(this,starting==null?"Waiting for engine cleanup":starting.status(),Toast.LENGTH_LONG).show();return;}
    if (changingEpisode) return;
    if (attempt + 1 >= alternatives.size()) {
      if (!automatic) {
        setControlsVisible(true);
        showSourceOptions();
      }
      return;
    }
    resumeAfterSwitch = pendingResume >= 0 ? pendingResume : Math.max(resumeAfterSwitch, Math.max(0, player.getTime()));
    TorrentEngine old = StreamService.engine;
    if (old != null) old.closed = true;
    player.stop();
    Catalog.Source next = alternatives.get(++attempt);
    source = next.url;
    key = positionKey();
    getIntent()
        .putExtra("source", source)
        .putExtra("fileIndex", next.fileIndex)
        .putExtra("filename", next.filename);
    ++playbackVersion;
    skipRequested = false;
    segments = new ArrayList<>();
    activeSegment = null;
    skipSegment.setVisibility(View.GONE);
    subtitleSearch.reset();
    opened = false;
    mediaSet = false;
    startupRetries = 0;
    videoOutputs = 0;
    softwareDecoder = false;
    playedVideo = false;
    sourceFailed = false; startupExhausted=false;
    userPaused = false;
    attemptStarted = SystemClock.elapsedRealtime();
    lastProgressAt = attemptStarted;
    lastReceived = 0;
    status.setText(
        "Trying source " + (attempt + 1) + " of " + alternatives.size() + " · " + next.label);
    subtitleStatus.setText("");
    pause.setImageResource(R.drawable.ic_pause);
    pause.setContentDescription("Pause");
    setControlsVisible(true);
    startStream();
  }

  void immersive() {
    getWindow()
        .getDecorView()
        .setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
  }

  void scheduleHide() {
    ui.removeCallbacks(hideControls);
    ui.postDelayed(hideControls, 3500);
  }

  void setControlsVisible(boolean visible) {
    controlsVisible = visible;
    topControls.setVisibility(visible ? View.VISIBLE : View.GONE);
    bottomControls.setVisibility(visible ? View.VISIBLE : View.GONE);
    if (visible) scheduleHide();
    else {
      ui.removeCallbacks(hideControls);
      video.requestFocus();
      immersive();
    }
  }

  @Override
  public boolean dispatchTouchEvent(MotionEvent event) {
    if (event.getActionMasked() == MotionEvent.ACTION_DOWN && controlsVisible) scheduleHide();
    return super.dispatchTouchEvent(event);
  }

  @Override
  public boolean dispatchKeyEvent(KeyEvent event) {
    int key = event.getKeyCode();
    boolean navigation =
        key == KeyEvent.KEYCODE_DPAD_UP
            || key == KeyEvent.KEYCODE_DPAD_DOWN
            || key == KeyEvent.KEYCODE_DPAD_LEFT
            || key == KeyEvent.KEYCODE_DPAD_RIGHT
            || key == KeyEvent.KEYCODE_DPAD_CENTER
            || key == KeyEvent.KEYCODE_ENTER;
    if (event.getAction() == KeyEvent.ACTION_DOWN && navigation) {
      if (!controlsVisible) {
        setControlsVisible(true);
        pause.requestFocus();
        return true;
      }
      scheduleHide();
    }
    return super.dispatchKeyEvent(event);
  }

  @Override
  public void onWindowFocusChanged(boolean focused) {
    super.onWindowFocusChanged(focused);
    if (focused && topControls != null) {
      immersive();
      scheduleHide();
    }
  }

  ImageButton button(int icon, String description, LinearLayout row, Runnable run) {
    ImageButton b = new ImageButton(this);
    b.setImageResource(icon);
    b.setContentDescription(description);
    b.setTooltipText(description);
    android.graphics.drawable.StateListDrawable bg =
        new android.graphics.drawable.StateListDrawable();
    bg.addState(
        new int[] {android.R.attr.state_focused},
        new android.graphics.drawable.ColorDrawable(0xff2389cf));
    bg.addState(new int[] {}, new android.graphics.drawable.ColorDrawable(0xff172338));
    b.setBackground(bg);
    int height = (int) (52 * getResources().getDisplayMetrics().density);
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, height, 1);
    params.setMargins(6, 4, 6, 4);
    row.addView(b, params);
    b.setOnClickListener(
        v -> {
          setControlsVisible(true);
          run.run();
          scheduleHide();
        });
    return b;
  }

  boolean animePlayback(){return "animes".equals(getIntent().getStringExtra("activityKind"))||getIntent().getBooleanExtra("embeddedFirst",false);}
  String trackLanguage(int id,boolean audio){org.videolan.libvlc.interfaces.IMedia media=player.getMedia();if(media==null)return "";try{for(int i=0;i<media.getTrackCount();i++){org.videolan.libvlc.interfaces.IMedia.Track t=media.getTrack(i);if(t.id==id&&(audio?t.type==org.videolan.libvlc.interfaces.IMedia.Track.Type.Audio:t.type==org.videolan.libvlc.interfaces.IMedia.Track.Type.Text))return t.language==null?"":t.language;}}finally{media.release();}return "";}
  int preferredTrack(boolean audio,String language){MediaPlayer.TrackDescription[] tracks=audio?player.getAudioTracks():player.getSpuTracks();if(tracks==null)return -1;for(MediaPlayer.TrackDescription t:tracks)if(t.id>=0&&MediaTracks.language(trackLanguage(t.id,audio),t.name,language)&&(audio?!MediaTracks.commentary(t.name):!MediaTracks.partial(t.name)))return t.id;return -1;}
  void prepareTracks(){if(player==null||automaticTracksVersion==playbackVersion)return;automaticTracksVersion=playbackVersion;
    audioStatus.setVisibility(View.GONE);
    if(manualAudioVersion!=playbackVersion){String language=getSharedPreferences("playback",0).getString("audioLanguage","hi".equals(getIntent().getStringExtra("originalLanguage"))?"hi":"en");int id=preferredTrack(true,language);if(id>=0)player.setAudioTrack(id);else{audioStatus.setText((language.equals("hi")?"Hindi":"English")+" audio is not confirmed in this source. Use original audio with subtitles, or open Audio tracks / Try another source.");audioStatus.setVisibility(View.VISIBLE);}}

    if(!getIntent().getBooleanExtra("subtitlesEnabled",getSharedPreferences("subtitles",0).getBoolean("auto",true))){player.setSpuTrack(-1);return;}
    if(manualSubtitleVersion==playbackVersion)return;
    String language=getIntent().getStringExtra("subtitleLanguage");if(language==null)language=getSharedPreferences("subtitles",0).getString("language","en");int embedded=preferredTrack(false,language);if(embedded>=0){player.setSpuTrack(embedded);subtitleStatus.setText("Embedded "+(language.equals("hi")?"Hindi":"English")+" subtitles");}else findSubtitles(true);
  }
  void audioMenu(){setControlsVisible(true);MediaPlayer.TrackDescription[] tracks=player.getAudioTracks();if(tracks==null||Arrays.stream(tracks).noneMatch(t->t.id>=0)){new AlertDialog.Builder(this).setTitle("Audio unavailable").setMessage("This source has no playable audio track yet. Try another source or return to title details to choose another quality.").setPositiveButton("Try another source",(d,n)->switchSource(false)).setNegativeButton("Keep video",null).show();return;}String[] names=new String[tracks.length];int selected=-1;for(int i=0;i<tracks.length;i++){names[i]=tracks[i].name+(tracks[i].id==player.getAudioTrack()?" · selected":"");if(tracks[i].id==player.getAudioTrack())selected=i;}new AlertDialog.Builder(this).setTitle("Audio tracks in this source").setSingleChoiceItems(names,selected,(dialog,n)->{int id=tracks[n].id;if(player.setAudioTrack(id)){audioStatus.setVisibility(View.GONE);manualAudioVersion=playbackVersion;String lang=trackLanguage(id,true);if(lang.equals("eng"))lang="en";if(lang.equals("hin"))lang="hi";if(!lang.isEmpty())getSharedPreferences("playback",0).edit().putString("audioLanguage",lang).apply();subtitleStatus.setText("Audio: "+tracks[n].name);}else subtitleStatus.setText("Unable to select that audio track");dialog.dismiss();}).setNegativeButton("Cancel",null).show();}
  void embeddedSubtitles(){MediaPlayer.TrackDescription[] tracks=player.getSpuTracks();if(tracks==null||tracks.length==0){subtitleStatus.setText("No embedded subtitle tracks in this source");return;}String[] labels=new String[tracks.length];for(int i=0;i<tracks.length;i++)labels[i]=tracks[i].name+(MediaTracks.partial(tracks[i].name)?" · signs/songs only":"")+(tracks[i].id==player.getSpuTrack()?" · selected":"");new AlertDialog.Builder(this).setTitle("Embedded subtitles").setItems(labels,(d,n)->{manualSubtitleVersion=playbackVersion;subtitleChoice++;if(player.setSpuTrack(tracks[n].id))subtitleStatus.setText("Subtitles: "+labels[n]);else subtitleStatus.setText("Unable to select that subtitle track");}).setNegativeButton("Cancel",null).show();}
  void subtitleMenu(){setControlsVisible(true);new AlertDialog.Builder(this).setTitle("Subtitles").setItems(new String[]{"Embedded subtitle tracks","Find online subtitles","Choose a local file","Language: English / Hindi","OpenSubtitles account","Turn subtitles off"},(d,n)->{if(n==0)embeddedSubtitles();else if(n==1)findSubtitles(false);else if(n==2){manualSubtitleVersion=playbackVersion;subtitleChoice++;startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),30);}else if(n==3)new AlertDialog.Builder(this).setTitle("Subtitle language").setItems(new String[]{"English","Hindi"},(dialog,i)->{getSharedPreferences("subtitles",0).edit().putString("language",i==0?"en":"hi").apply();getIntent().putExtra("subtitleLanguage",i==0?"en":"hi");findSubtitles(false);}).show();else if(n==4)startActivity(new Intent(this,SubtitleSettingsActivity.class));else{manualSubtitleVersion=playbackVersion;subtitleChoice++;player.setSpuTrack(-1);subtitleStatus.setText("Subtitles off");}}).setNegativeButton("Cancel",null).show();}

  void findSubtitles(boolean automatic) {
    if(!automatic)subtitleChoice++;
    final int choice=subtitleChoice;
    final long searchSerial=subtitleSearch.begin(automatic);
    if(searchSerial==0)return;
    final int requestAttempt = attempt;
    final int requestVersion = playbackVersion;
    OpenSubtitles api = new OpenSubtitles(this);
    if (!api.configured()&&!animePlayback()) {
      subtitleSearch.finish(searchSerial);
      if (!automatic) startActivity(new Intent(this, SubtitleSettingsActivity.class));
      return;
    }
    subtitleStatus.setText("Finding subtitles…");
    String imdb = getIntent().getStringExtra("imdb"),
        title = getIntent().getStringExtra("title"),
        language =
            getIntent().getStringExtra("subtitleLanguage") == null
                ? getSharedPreferences("subtitles", 0).getString("language", "en")
                : getIntent().getStringExtra("subtitleLanguage");
    int season = getIntent().getIntExtra("season", 0),
        episode = getIntent().getIntExtra("episode", 0);
    subtitleWorker.execute(
        () -> {
          try {
            TorrentEngine engine = StreamService.engine;
            String hash = engine == null ? "" : engine.movieHash();
            java.util.List<SubtitleQuery.Result> results = new ArrayList<>();
            Exception lookupFailure=null;
            if(animePlayback()&&engine!=null&&!engine.fingerprint().isEmpty())try{results.addAll(AnimeSubtitles.search(engine.fingerprint(),engine.video==null?"":engine.video.getName(),language));}catch(Exception error){lookupFailure=error;}
            if(results.isEmpty()&&api.configured())try{results.addAll(api.search(imdb,season,episode,title,language,hash,engine==null?0:engine.size));}catch(Exception error){lookupFailure=error;}
            if(results.isEmpty()&&lookupFailure!=null)throw lookupFailure;
            ui.post(
                () -> {
                  if(!subtitleSearch.finish(searchSerial))return;
                  if (isDestroyed()
                      || (attempt != requestAttempt || playbackVersion != requestVersion)||choice!=subtitleChoice) return;
                  if (results.isEmpty()) {
                    subtitleStatus.setText(
                        "No " + (language.equals("hi") ? "Hindi" : "English") + " subtitles found");
                    return;
                  }
                  if (automatic){SubtitleQuery.Result selected=null;for(SubtitleQuery.Result r:results)if(!r.forced){selected=r;break;}if(selected!=null)downloadSubtitle(selected);else subtitleStatus.setText("Only signs/songs subtitles found. Choose a track manually.");}
                  else {
                    String[] labels = new String[results.size()];
                    for (int i = 0; i < labels.length; i++) labels[i] = results.get(i).label;
                    new AlertDialog.Builder(this)
                        .setTitle("Choose subtitles")
                        .setItems(labels, (d, n) -> downloadSubtitle(results.get(n)))
                        .setNegativeButton("Cancel", null)
                        .show();
                  }
                });
          } catch (Exception e) {
            Diagnostics.failure("subtitle.failed","subtitles","download",e);
            ui.post(
                () -> {
                  if(!subtitleSearch.finish(searchSerial))return;
                  if (!isDestroyed()
                      && attempt == requestAttempt
                      && playbackVersion == requestVersion&&choice==subtitleChoice) subtitleStatus.setText("Subtitle search failed. Try again.");
                });
          }
        });
  }

  void downloadSubtitle(SubtitleQuery.Result result) {
    final int requestAttempt = attempt;
    final int requestVersion = playbackVersion;
    manualSubtitleVersion=playbackVersion;
    final int choice=++subtitleChoice;
    subtitleStatus.setText("Downloading subtitles…");
    subtitleWorker.execute(
        () -> {
          try {
            if(result.provider.equals("tsukihime")){File file=AnimeSubtitles.download(result,getCacheDir());ui.post(()->{if(!isDestroyed()&&attempt==requestAttempt&&playbackVersion==requestVersion&&choice==subtitleChoice){subtitleStatus.setText(player.addSlave(Media.Slave.Type.Subtitle,Uri.fromFile(file),true)?"Subtitle track attached: "+result.label:"Player could not attach this subtitle track");}});return;}
            File existing =
                new File(
                    getCacheDir(),
                    "opensubtitles-"
                        + (result.provider.equals("org") ? "org-" : "")
                        + result.fileId
                        + ".srt");
            File file =
                existing.exists()
                    ? existing
                    : new OpenSubtitles(this).download(result, getCacheDir());
            ui.post(
                () -> {
                  if (!isDestroyed()
                      && attempt == requestAttempt
                      && playbackVersion == requestVersion&&choice==subtitleChoice) {
                    subtitleStatus.setText(player.addSlave(Media.Slave.Type.Subtitle, Uri.fromFile(file), true)
                        ? "Subtitle track attached: " + result.label : "Player could not attach this subtitle track");
                  }
                });
          } catch (Exception e) {
            Diagnostics.failure("subtitle.failed","subtitles","download",e);
            ui.post(
                () -> {
                  if (!isDestroyed()
                      && attempt == requestAttempt
                      && playbackVersion == requestVersion&&choice==subtitleChoice) subtitleStatus.setText("Subtitle download failed. Try another result.");
                });
          }
        });
  }

  final Runnable tick =
      new Runnable() {

        public void run() {
          if (isFinishing()) return;
          TorrentEngine e = StreamService.engine;
          boolean currentEngine=e!=null&&source.equals(e.sourceUrl)&&java.util.Objects.equals(e.episodeIdentity,getIntent().getStringExtra("episodeIdentity"));
          if (mediaSet && videoOutputs > 0 && player.isPlaying() && player.getTime() > 1000) {
            if(!playedVideo)Diagnostics.event("player.video_ready");
            playedVideo = true;
          }
          if(playedVideo&&currentEngine&&!e.closed){
            if(cacheCommitted!=e&&StreamService.retiring==null&&hasRenderedVideo()){cacheCommitted=e;StreamService.playing(getApplicationContext(),e,getIntent().getStringExtra("episodeIdentity"));}
            EpisodePreload.consider(PlayerActivity.this,e,episodeQueue,neighbour(1));
          }
          boolean shutdownUnconfirmed = !playedVideo
              && (!currentEngine || e.closed || e.url == null)
              && RemoteTorrentEngine.shutdownUnconfirmed();
          if (shutdownUnconfirmed) {
            if (!WORKER_STOP_MESSAGE.contentEquals(status.getText())) {
              status.setText(WORKER_STOP_MESSAGE);
              setControlsVisible(true);
            }
            ui.postDelayed(this, 1000);
            return;
          }
          if(currentEngine&&e.closed&&!playedVideo)sourceFailed=true;
          if(currentEngine&&e.storageFailure&&!startupExhausted){persistProgress(false);startupExhausted=true;userPaused=true;player.pause();episodeMessage=e.message;nextSource.setEnabled(false);setControlsVisible(true);new AlertDialog.Builder(PlayerActivity.this).setTitle("Video storage needs attention").setMessage(e.message).setPositiveButton("Playback & storage",(d,w)->{stopService(new Intent(PlayerActivity.this,StreamService.class));startActivity(new Intent(PlayerActivity.this,PlaybackSettingsActivity.class));finish();}).setNegativeButton("Stop",(d,w)->finish()).show();}
          long now = SystemClock.elapsedRealtime();
          if(opened&&mediaSet&&player!=null)tryResumeSeek(now);
          if(player!=null&&playbackStall.sample(now,Math.max(0,player.getTime()),Math.max(0,player.getLength()),playedVideo&&!userPaused&&!dragging&&pendingSeek<0&&viewsAttached&&hasWindowFocus())){Diagnostics.event("torrent.stalled");DiagnosticPlayback.sample(PlayerActivity.this,player,currentEngine?e:null,softwareDecoder,diagnosticBufferPercent);episodeMessage="Playback has stalled. Try another source or a lower quality.";setControlsVisible(true);}else if(playbackStall.advancedAt==now&&episodeMessage!=null&&episodeMessage.startsWith("Playback has stalled"))episodeMessage=null;
          if(now-watchingActivityAt>=30000){watchingActivityAt=now;WatchingActivity.report(PlayerActivity.this,userPaused||!viewsAttached||opened&&!player.isPlaying()&&!diagnosticBuffering?"paused":playedVideo&&player.isPlaying()&&!diagnosticBuffering?"playing":mediaSet?"buffering":"starting");}
          if(mediaSet&&player.isPlaying()&&player.getTime()>1500&&videoOutputs==0&&diagnosticAudioOnlyVersion!=playbackVersion){diagnosticAudioOnlyVersion=playbackVersion;try{Diagnostics.event("player.audio_only",new org.json.JSONObject().put("attempt",attempt).put("decoder",softwareDecoder?"software":"auto"));}catch(Exception ignored){}}
          if(currentEngine&&now-diagnosticSampleAt>=30000){diagnosticSampleAt=now;DiagnosticPlayback.sample(PlayerActivity.this,player,currentEngine?e:null,softwareDecoder,diagnosticBufferPercent);}
          if (mediaSet
              && mediaOpenedAt > 0
              && !playedVideo
              && !userPaused
              && hasWindowFocus()
              && StartupRecovery.reopen(now, mediaOpenedAt, startupRetries, sourceFailed)) {
            resumeAfterSwitch = startupPosition;
            if (startupPosition == 0) getIntent().putExtra("startFromBeginning", true);
            player.stop();
            videoOutputs = 0;
            ++playbackVersion;
            opened = false;
            subtitleSearch.reset();
            mediaSet = false;
            sourceFailed = false; startupExhausted=false;
            softwareDecoder = ++startupRetries == 2;
            lastProgressAt = now;
          }
          if (currentEngine && e.receivedBytes > lastReceived) {
            lastReceived = e.receivedBytes;
            lastProgressAt = SystemClock.elapsedRealtime();
          }
          if (!playedVideo
              && !StreamService.startupBlocked()&&!(currentEngine&&e.startup.active)
              && !userPaused
              && alternatives.size() > attempt + 1
              && (!mediaSet || startupRetries >= 2)
              && hasWindowFocus()
              && EpisodeRecovery.retry(
                  SystemClock.elapsedRealtime(), attemptStarted, lastProgressAt, sourceFailed)) {
            switchSource(true);
            ui.postDelayed(this, 1000);
            return;
          }
          if(currentEngine&&!startupExhausted&&hasWindowFocus()&&EpisodeRecovery.exhausted(mediaSet,playedVideo,userPaused,alternatives.size()<=attempt+1,e.startup.active,StreamService.startupBlocked(),now,attemptStarted,lastProgressAt,sourceFailed)){
            startupExhausted=true;
            episodeMessage=sourceFailed?"This source could not start. "+e.message+". Return to title details and choose another source or quality.":e.diagnosticPeers==0?"No peers are supplying this source. Return to title details and choose another source or quality.":"This source did not provide playable startup data. Return to title details and choose another source or quality.";
            e.closed=true; // The service closes the worker off the UI thread and retains its lease until death is confirmed.
            try{Diagnostics.event("torrent.stalled",new org.json.JSONObject().put("reason",sourceFailed?"unknown":"timeout").put("elapsedMs",Math.max(0,now-attemptStarted)).put("peers",e.diagnosticPeers));}catch(Exception ignored){}
            setControlsVisible(true);
          }
          if (!playedVideo
              && mediaSet
              && startupRetries >= 2
              && alternatives.size() <= attempt + 1
              && (sourceFailed || now - mediaOpenedAt >= 45000)) {
            episodeMessage = "Video could not start. Go back and choose another quality or source.";
            setControlsVisible(true);
          } else if (playedVideo
              && episodeMessage != null
              && episodeMessage.startsWith("Video could not start")) {
            episodeMessage = null;
          }
          if (currentEngine
              && e.fileIndex == getIntent().getIntExtra("fileIndex", -1)) {
            status.setText(
                episodeMessage != null
                    ? episodeMessage
                    : (alternatives.size() > 1
                            ? "Source " + (attempt + 1) + "/" + alternatives.size() + " · "
                            : "")
                        + e.status());
            if (e.url != null && !mediaSet && !userPaused && viewsAttached && hasWindowFocus()) {
              Media media = new Media(vlc, Uri.parse(e.url));
              media.addOption(":http-proxy=");
              if (DeviceProfile.lite(PlayerActivity.this)) media.addOption(":avcodec-threads=2");
              media.addOption(":http-reconnect");
              media.setHWDecoderEnabled(!softwareDecoder, false);
              player.setMedia(media);
              media.release();
              player.play();
              mediaSet = true;
              mediaOpenedAt = SystemClock.elapsedRealtime();
            }
          }
          long len = player.getLength(), p = player.getTime();
          if (len > 0) lastLength = len;
          if (p >= 0) lastPosition = p;
          if (playedVideo
              && player.isPlaying()
              && SystemClock.elapsedRealtime() - lastProgressSave >= 10000) {
            persistProgress(false);
            lastProgressSave = SystemClock.elapsedRealtime();
          }
          if (mediaSet && playedVideo) requestSegments(len);
          updateSegment(p);
          if(!endedHandled&&episodeQueue!=null&&completionTail.sample(SystemClock.elapsedRealtime(),p,len,playedVideo&&!userPaused&&!changingEpisode&&viewsAttached&&hasWindowFocus())){try{Diagnostics.event("player.ended",new org.json.JSONObject().put("reason","decoder"));}catch(Exception ignored){}WatchingActivity.report(PlayerActivity.this,"stopped");episodeEnded();}
          if (pendingAuto
              && !userPaused
              && getSharedPreferences("playback", 0).getBoolean("autoNext", true)
              && hasWindowFocus()
              && viewsAttached
              && !changingEpisode) changeEpisode(1, true);
          if (len > 0) {
            if (!dragging) seek.setProgress((int) (p * 10000 / len));
            time.setText(clock(p) + " / " + clock(len));
          }
          ui.postDelayed(this, 1000);
        }
      };

  public boolean onKeyDown(int code, KeyEvent event) {
    if (event.getRepeatCount() == 0
        && (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_SPACE)) {
      pause.performClick();
      return true;
    }
    if (code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
      if (event.getRepeatCount() == 0)
        changeEpisode(code == KeyEvent.KEYCODE_MEDIA_NEXT ? 1 : -1, false);
      return true;
    }
    if (code == KeyEvent.KEYCODE_MEDIA_STOP) {
      finish();
      return true;
    }
    if (code == KeyEvent.KEYCODE_MEDIA_REWIND || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
      seekTo(Math.max(0, player.getTime() + (code == KeyEvent.KEYCODE_MEDIA_REWIND ? -10000 : 10000)));
      return true;
    }
    return super.onKeyDown(code, event);
  }

  static String clock(long t) {
    long s = Math.max(0, t / 1000);
    return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
  }

  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request == 30 && result == RESULT_OK && data != null) {
      try {
        File f = new File(getCacheDir(), "selected-subtitles.srt");
        try (InputStream in = getContentResolver().openInputStream(data.getData());
            FileOutputStream out = new FileOutputStream(f)) {
          if (in == null) throw new IOException("Cannot open subtitles");
          byte[] b = new byte[8192];
          int n;
          long total = 0;
          while ((n = in.read(b)) != -1) {
            total += n;
            if (total > 10 * 1024 * 1024) throw new IOException("Subtitle file too large");
            out.write(b, 0, n);
          }
        }
        player.addSlave(Media.Slave.Type.Subtitle, Uri.fromFile(f), true);
      } catch (Exception e) {
        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
      }
    }
  }

  @Override
  protected void onStart() {
    super.onStart();
    if (player != null && !viewsAttached) {
      player.attachViews(video, null, true, true);
      viewsAttached = true;
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (player != null && resumeOnReturn) {
      resumeOnReturn = false;
      player.play();
      pause.setImageResource(R.drawable.ic_pause);
      pause.setContentDescription("Pause");
    }
  }

  @Override
  protected void onStop() {
    persistProgress(false);
    WatchSync.request(this, true);
    if (player != null) {
      resumeOnReturn = !isFinishing() && player.isPlaying() && !userPaused;
      if (player.isPlaying()) player.pause();
      if (viewsAttached) {
        player.detachViews();
        viewsAttached = false;
      }
    }
    super.onStop();
  }

  protected void onDestroy() {
    WatchingActivity.report(this,"stopped");Diagnostics.event("player.closed");
    TorrentEngine activeEngine = StreamService.engine;
    if (activeEngine != null) activeEngine.closed = true;
    stopService(new Intent(this, StreamService.class));
    ++playbackVersion;
    episodeWorker.shutdownNow();
    subtitleWorker.shutdownNow();
    ui.removeCallbacksAndMessages(null);
    if (player != null) {
      persistProgress(false);
      getPreferences(0).edit().putLong(key, Math.max(0, player.getTime())).apply();
      player.stop();
      if (viewsAttached) player.detachViews();
      player.release();
    }
    if (vlc != null) vlc.release();
    stopService(new Intent(this, StreamService.class));
    super.onDestroy();
  }
}
