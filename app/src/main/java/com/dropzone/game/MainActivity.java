package com.dropzone.game;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONObject;

import androidx.annotation.NonNull;

import com.google.android.gms.ads.AdListener;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.interstitial.InterstitialAd;
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;

/**
 * Full-screen landscape WebView that runs the bundled game (assets/index.html) offline,
 * plus AdMob ads: a banner on the lobby / result screens and an interstitial after a match.
 * The game asks for ads through the JavaScript bridge "AndroidAds".
 */
public class MainActivity extends Activity {
    // Google's official TEST ad unit IDs. Replace with your own AdMob unit IDs before publishing.
    private static final String BANNER_ID = "ca-app-pub-3940256099942544/6300978111";
    private static final String INTERSTITIAL_ID = "ca-app-pub-3940256099942544/1033173712";

    private WebView web;
    private AdView banner;
    private InterstitialAd interstitial;
    private boolean adsReady = false;
    private boolean wantBanner = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String bannerState = "loading", interState = "loading";

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (Build.VERSION.SDK_INT >= 28) {
            getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        FrameLayout root = new FrameLayout(this);

        web = new WebView(this);
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);                 // lobby settings are remembered
        s.setMediaPlaybackRequiresUserGesture(false); // game sounds
        s.setAllowFileAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) { pushStatus(); }
        });
        web.setWebChromeClient(new WebChromeClient());
        web.setBackgroundColor(0xFF0B0F14);
        web.addJavascriptInterface(new AdsBridge(), "AndroidAds");
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Banner ad, bottom centre, hidden until the game asks for it
        banner = new AdView(this);
        banner.setAdUnitId(BANNER_ID);
        banner.setAdSize(AdSize.BANNER);
        banner.setVisibility(View.GONE);
        banner.setAdListener(new AdListener() {
            @Override public void onAdLoaded() {
                bannerState = "loaded"; pushStatus();
                banner.setVisibility(wantBanner ? View.VISIBLE : View.GONE);
            }
            @Override public void onAdFailedToLoad(@NonNull LoadAdError e) {
                bannerState = "failed (code " + e.getCode() + ": " + e.getMessage() + ") - retrying"; pushStatus();
                handler.postDelayed(() -> banner.loadAd(new AdRequest.Builder().build()), 30000);
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        root.addView(banner, lp);

        setContentView(root);
        hideSystemBars();

        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else web.loadUrl("file:///android_asset/index.html");

        // Initialise AdMob, then load the ads. If the init callback is slow, load anyway after 6 s.
        MobileAds.initialize(this, status -> startAds());
        handler.postDelayed(this::startAds, 6000);
    }

    private void startAds() {
        if (adsReady) return;
        adsReady = true;
        banner.loadAd(new AdRequest.Builder().build());
        loadInterstitial();
    }

    // Shows ad progress under the DEPLOY button so problems can be seen on the phone
    private void pushStatus() {
        final String msg = "App v" + BuildConfig.VERSION_NAME + " · Banner ad: " + bannerState + " · Full-screen ad: " + interState;
        runOnUiThread(() -> web.evaluateJavascript("window.__adStatus&&window.__adStatus(" + JSONObject.quote(msg) + ")", null));
    }

    private void loadInterstitial() {
        InterstitialAd.load(this, INTERSTITIAL_ID, new AdRequest.Builder().build(), new InterstitialAdLoadCallback() {
            @Override public void onAdLoaded(@NonNull InterstitialAd ad) {
                interstitial = ad; interState = "ready"; pushStatus();
                ad.setFullScreenContentCallback(new FullScreenContentCallback() {
                    @Override public void onAdDismissedFullScreenContent() { interstitial = null; interState = "loading"; hideSystemBars(); loadInterstitial(); }
                    @Override public void onAdFailedToShowFullScreenContent(@NonNull com.google.android.gms.ads.AdError e) { interstitial = null; loadInterstitial(); }
                });
            }
            @Override public void onAdFailedToLoad(@NonNull LoadAdError e) {
                interstitial = null; interState = "failed (code " + e.getCode() + ": " + e.getMessage() + ") - retrying"; pushStatus();
                handler.postDelayed(MainActivity.this::loadInterstitial, 30000);
            }
        });
    }

    /** Called from the game's JavaScript. */
    private class AdsBridge {
        @JavascriptInterface
        public void showBanner(boolean show) {
            runOnUiThread(() -> {
                wantBanner = show;
                if (!show) banner.setVisibility(View.GONE);
                else { banner.setVisibility(View.VISIBLE); banner.bringToFront(); }
            });
        }

        @JavascriptInterface
        public void showInterstitial() {
            runOnUiThread(() -> {
                if (interstitial != null) interstitial.show(MainActivity.this);
                else if (adsReady) loadInterstitial();
            });
        }
    }

    private void hideSystemBars() {
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    @Override
    protected void onPause() { super.onPause(); web.onPause(); if (banner != null) banner.pause(); }

    @Override
    protected void onResume() { super.onResume(); web.onResume(); if (banner != null) banner.resume(); hideSystemBars(); }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        // Let the game handle Back first: pause during a match, leave the results screen, close error boxes.
        if (web != null) {
            web.evaluateJavascript("(window.__onBack && window.__onBack()) ? 'yes' : 'no'", res -> {
                if (res == null || !res.contains("yes")) askExit();
            });
            return;
        }
        askExit();
    }

    private void askExit() {
        new AlertDialog.Builder(this)
                .setMessage("Exit DropZone?")
                .setPositiveButton("Exit", (d, w) -> finish())
                .setNegativeButton("Keep playing", (d, w) -> hideSystemBars())
                .show();
    }

    @Override
    protected void onDestroy() {
        if (banner != null) banner.destroy();
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
