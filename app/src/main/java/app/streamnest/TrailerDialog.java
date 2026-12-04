package app.streamnest;

import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

final class TrailerDialog {
  static void show(MainActivity activity, String value) {
    String id = Trailers.videoId(value);
    if (id.isEmpty()) return;
    String embed = "https://www.youtube.com/embed/" + id;
    Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
    LinearLayout root = new LinearLayout(activity);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(android.graphics.Color.BLACK);
    LinearLayout actions = new LinearLayout(activity);
    actions.setGravity(android.view.Gravity.CENTER_VERTICAL);
    actions.setPadding(activity.dp(12), 0, activity.dp(12), 0);
    TextView heading = activity.text("Trailer", 17, -1);
    actions.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
    ViewGroup.LayoutParams fill = new LinearLayout.LayoutParams(-1, 0, 1);
    activity.button("Close trailer", actions, dialog::dismiss).requestFocus();
    activity.button("Open in YouTube", actions, () -> {
      dialog.dismiss();
      try {
        activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Trailers.url(id))));
      } catch (ActivityNotFoundException error) {
        activity.toast(new Exception("Install YouTube or a browser to watch this trailer"));
      }
    });
    root.addView(actions, new LinearLayout.LayoutParams(-1, -2));
    try {
      WebView player = new WebView(activity);
      root.addView(player, fill);
      player.setContentDescription("YouTube trailer player");
      player.getSettings().setJavaScriptEnabled(true);
      player.getSettings().setDomStorageEnabled(true);
      player.getSettings().setAllowFileAccess(false);
      player.getSettings().setAllowContentAccess(false);
      player.setWebViewClient(new WebViewClient() {
        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
          return request.isForMainFrame();
        }
        @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
          dialog.dismiss();
          return true;
        }
      });
      dialog.setOnDismissListener(ignored -> {
        root.removeView(player);
        player.destroy();
      });
      player.loadDataWithBaseURL("https://" + activity.getPackageName() + "/", "<!doctype html>"
          + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
          + "<style>html,body,iframe{width:100%;height:100%;margin:0;border:0;background:#000}</style>"
          + "<iframe title='YouTube trailer' src='" + embed + "?playsinline=1' "
          + "referrerpolicy='strict-origin-when-cross-origin' allow='encrypted-media; picture-in-picture'></iframe>",
          "text/html", "UTF-8", null);
    } catch (RuntimeException unavailable) {
      TextView message = activity.text("Embedded playback is unavailable on this device.", 16, -1);
      root.addView(message, fill);
    }
    dialog.setContentView(root);
    SafeArea.apply(dialog.getWindow());
    dialog.show();
    dialog.getWindow().setLayout(-1, -1);
  }
}
