package com.banshpallabs.ekant;

import android.app.Activity;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.google.android.gms.ads.AdListener;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.AdError;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.appopen.AppOpenAd;
import com.google.android.gms.ads.interstitial.InterstitialAd;
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;
import com.google.android.gms.ads.rewarded.RewardedAd;
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback;
import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.UserMessagingPlatform;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * All advertising in one place. Rules (kept deliberately polite so AdMob policy is never at risk):
 * <ul>
 * <li>Nothing loads until the privacy-consent step (UMP) allows it: EEA/UK users see Google's
 *     consent form first; everyone can change it later in Settings → Privacy choices.</li>
 * <li>No ads on the chat screen, while a reply is being written, or over the very first launch.</li>
 * <li>App open: when the user comes back to Ekant after 30 s or more, or at a cold start if the ad is
 *     ready within 4 s and the user has not touched the screen yet.</li>
 * <li>Interstitial: only when the user starts a new chat after finishing one, at most every 3 min.</li>
 * <li>Banner: bottom of Models, Settings and Guide.</li>
 * <li>Rewarded: optional, from Settings; watching one removes all ads for 2 hours.</li>
 * <li>Debug builds use Google's test ads (see app/build.gradle.kts).</li>
 * </ul>
 */
public final class Ads {
    private static final String TAG = "EkantAds";
    private static final long AD_FREE_MS = 2 * 3600_000L;
    private static final long AD_FREE_MAX_MS = 6 * 3600_000L;
    private static final long INTERSTITIAL_GAP_MS = 3 * 60_000L;
    private static final long APP_OPEN_GAP_MS = 60_000L;
    private static final long APP_OPEN_MIN_AWAY_MS = 30_000L;
    private static final long APP_OPEN_TTL_MS = 4 * 3600_000L;
    private static final long COLD_START_WAIT_MS = 4_000L;

    private final MainActivity a;
    private final Prefs prefs;
    private ConsentInformation consent;
    private final AtomicBoolean initStarted = new AtomicBoolean();
    private boolean ready;

    private AppOpenAd appOpen;
    private long appOpenLoadedAt;
    private boolean appOpenLoading;
    private InterstitialAd interstitial;
    private boolean interstitialLoading;
    private RewardedAd rewarded;
    private boolean rewardedLoading;
    private FrameLayout bannerSlot;
    private AdView banner;
    private boolean bannerLoaded;

    private boolean showingFullScreen;
    private long lastFullScreen;
    private long stoppedAt;
    private boolean externalActivity;
    private boolean coldStartPending;
    private Runnable onAdFreeChanged;

    Ads(MainActivity a) {
        this.a = a;
        this.prefs = a.prefs();
    }

    // ---- consent + start ------------------------------------------------------------------------

    /** Call once from onCreate. */
    void start(boolean coldStart) {
        int launches = prefs.launches() + (coldStart ? 1 : 0);
        if (coldStart) prefs.launches(launches);
        // never on the very first launch: the user should meet the app before any ad
        coldStartPending = coldStart && launches >= 2;
        if (coldStartPending) a.handler().postDelayed(() -> coldStartPending = false, COLD_START_WAIT_MS);

        consent = UserMessagingPlatform.getConsentInformation(a);
        ConsentRequestParameters params = new ConsentRequestParameters.Builder().build();
        try {
            consent.requestConsentInfoUpdate(a, params,
                    () -> {
                        // a consent form is about to interrupt this start: no app open ad on top of it
                        if (consent.getConsentStatus() == ConsentInformation.ConsentStatus.REQUIRED) coldStartPending = false;
                        UserMessagingPlatform.loadAndShowConsentFormIfRequired(a, formError -> {
                        if (formError != null) Log.w(TAG, "consent form: " + formError.getMessage());
                        if (consent.canRequestAds()) init();
                        if (onAdFreeChanged != null) onAdFreeChanged.run();
                        });
                    },
                    error -> {
                        Log.w(TAG, "consent info: " + error.getMessage());
                        if (consent.canRequestAds()) init();
                    });
        } catch (Throwable t) {
            Log.w(TAG, "consent unavailable", t);
        }
        // consent from an earlier session: start right away, in parallel with the update above
        if (consent.canRequestAds()) init();
    }

    private void init() {
        if (!initStarted.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                MobileAds.initialize(a.getApplicationContext(), status -> a.ui(() -> {
                    ready = true;
                    preload();
                    attachBannerIfNeeded();
                }));
            } catch (Throwable t) {
                Log.w(TAG, "ads init failed", t);
            }
        }, "ads-init").start();
    }

    /** True when Settings should show the "Privacy choices" button (EEA/UK and similar). */
    public boolean privacyOptionsRequired() {
        return consent != null && consent.getPrivacyOptionsRequirementStatus()
                == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED;
    }

    public void showPrivacyOptions() {
        UserMessagingPlatform.showPrivacyOptionsForm(a, err -> {
            if (err != null) Ui.toastSafe(a, "Could not open privacy choices: " + err.getMessage());
            if (consent.canRequestAds()) init();
        });
    }

    // ---- state ------------------------------------------------------------------------------------

    public boolean adFree() {
        return System.currentTimeMillis() < prefs.adFreeUntil();
    }

    public long adFreeUntil() {
        return prefs.adFreeUntil();
    }

    public void setOnAdFreeChanged(Runnable r) {
        onAdFreeChanged = r;
    }

    private boolean canShow() {
        return ready && consent != null && consent.canRequestAds() && !adFree() && online();
    }

    private boolean online() {
        try {
            ConnectivityManager cm = (ConnectivityManager) a.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkCapabilities nc = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return true;
        }
    }

    private static AdRequest request() {
        return new AdRequest.Builder().build();
    }

    private void preload() {
        if (!ready || !online()) return;
        if (!adFree()) {
            loadAppOpen();
            loadInterstitial();
        }
        loadRewarded();
    }

    // ---- lifecycle hooks from MainActivity ------------------------------------------------------

    /** The user touched the screen: a cold-start app open ad would now interrupt them. */
    void onUserTouch() {
        coldStartPending = false;
    }

    /** MainActivity is starting an activity of its own (file picker, camera, voice, share...). */
    void onExternalActivity() {
        externalActivity = true;
    }

    void onStop() {
        if (!showingFullScreen) stoppedAt = SystemClock.elapsedRealtime();
    }

    void onStart() {
        long away = stoppedAt == 0 ? 0 : SystemClock.elapsedRealtime() - stoppedAt;
        boolean fromOwnActivity = externalActivity;
        stoppedAt = 0;
        externalActivity = false;
        if (away > 0 && ready) preload();
        if (away >= APP_OPEN_MIN_AWAY_MS && !fromOwnActivity) showAppOpen();
    }

    void onResume() {
        if (banner != null) banner.resume();
    }

    void onPause() {
        if (banner != null) banner.pause();
    }

    void onDestroy() {
        if (banner != null) banner.destroy();
        banner = null;
    }

    // ---- app open -------------------------------------------------------------------------------

    private void loadAppOpen() {
        if (appOpenLoading || (appOpen != null && !appOpenExpired())) return;
        appOpenLoading = true;
        AppOpenAd.load(a, BuildConfig.AD_APP_OPEN, request(), new AppOpenAd.AppOpenAdLoadCallback() {
            @Override
            public void onAdLoaded(AppOpenAd ad) {
                appOpen = ad;
                appOpenLoadedAt = SystemClock.elapsedRealtime();
                appOpenLoading = false;
                if (coldStartPending) {
                    coldStartPending = false;
                    showAppOpen();
                }
            }

            @Override
            public void onAdFailedToLoad(LoadAdError e) {
                appOpenLoading = false;
                Log.i(TAG, "app open not loaded: " + e.getMessage());
            }
        });
    }

    private boolean appOpenExpired() {
        return SystemClock.elapsedRealtime() - appOpenLoadedAt > APP_OPEN_TTL_MS;
    }

    private void showAppOpen() {
        if (!canShow() || showingFullScreen || a.isFinishing()) return;
        if (sinceLastFullScreen() < APP_OPEN_GAP_MS || a.busy()) return;
        if (appOpen == null || appOpenExpired()) {
            appOpen = null;
            loadAppOpen();
            return;
        }
        AppOpenAd ad = appOpen;
        appOpen = null;
        ad.setFullScreenContentCallback(fullScreen(this::loadAppOpen));
        showingFullScreen = true;
        ad.show(a);
    }

    // ---- interstitial -------------------------------------------------------------------------

    private void loadInterstitial() {
        if (interstitialLoading || interstitial != null) return;
        interstitialLoading = true;
        InterstitialAd.load(a, BuildConfig.AD_INTERSTITIAL, request(), new InterstitialAdLoadCallback() {
            @Override
            public void onAdLoaded(InterstitialAd ad) {
                interstitial = ad;
                interstitialLoading = false;
            }

            @Override
            public void onAdFailedToLoad(LoadAdError e) {
                interstitialLoading = false;
                Log.i(TAG, "interstitial not loaded: " + e.getMessage());
            }
        });
    }

    /** The user finished a chat and tapped New chat: a natural break, the only interstitial slot. */
    public void onChatFinished() {
        if (!canShow() || showingFullScreen || a.busy()) return;
        if (sinceLastFullScreen() < INTERSTITIAL_GAP_MS) return;
        if (interstitial == null) {
            loadInterstitial();
            return;
        }
        InterstitialAd ad = interstitial;
        interstitial = null;
        ad.setFullScreenContentCallback(fullScreen(this::loadInterstitial));
        showingFullScreen = true;
        ad.show(a);
    }

    // ---- rewarded --------------------------------------------------------------------------------

    private void loadRewarded() {
        if (rewardedLoading || rewarded != null) return;
        rewardedLoading = true;
        RewardedAd.load(a, BuildConfig.AD_REWARDED, request(), new RewardedAdLoadCallback() {
            @Override
            public void onAdLoaded(RewardedAd ad) {
                rewarded = ad;
                rewardedLoading = false;
            }

            @Override
            public void onAdFailedToLoad(LoadAdError e) {
                rewardedLoading = false;
                Log.i(TAG, "rewarded not loaded: " + e.getMessage());
            }
        });
    }

    /** Settings → "Watch a video: no ads for 2 hours". */
    public void watchForAdFree() {
        if (!online()) {
            Ui.toastSafe(a, "Connect to the internet to watch the video");
            return;
        }
        if (consent == null || !consent.canRequestAds()) {
            Ui.toastSafe(a, "Ads are not available yet. Check Privacy choices.");
            return;
        }
        if (rewarded == null) {
            Ui.toastSafe(a, "The video is still loading. Try again in a few seconds.");
            if (ready) loadRewarded();
            return;
        }
        RewardedAd ad = rewarded;
        rewarded = null;
        ad.setFullScreenContentCallback(fullScreen(this::loadRewarded));
        showingFullScreen = true;
        ad.show(a, reward -> {
            long now = System.currentTimeMillis();
            long until = Math.max(now, prefs.adFreeUntil()) + AD_FREE_MS;
            prefs.adFreeUntil(Math.min(until, now + AD_FREE_MAX_MS));
            a.ui(() -> {
                hideBanner();
                if (onAdFreeChanged != null) onAdFreeChanged.run();
                Ui.toastSafe(a, "Thanks! No ads for the next 2 hours.");
            });
        });
    }

    // ---- shared full-screen callback ------------------------------------------------------------

    private long sinceLastFullScreen() {
        return lastFullScreen == 0 ? Long.MAX_VALUE : SystemClock.elapsedRealtime() - lastFullScreen;
    }

    private FullScreenContentCallback fullScreen(Runnable reload) {
        return new FullScreenContentCallback() {
            @Override
            public void onAdShowedFullScreenContent() {
                lastFullScreen = SystemClock.elapsedRealtime();
            }

            @Override
            public void onAdDismissedFullScreenContent() {
                showingFullScreen = false;
                lastFullScreen = SystemClock.elapsedRealtime();
                stoppedAt = 0;
                reload.run();
            }

            @Override
            public void onAdFailedToShowFullScreenContent(AdError e) {
                showingFullScreen = false;
                Log.i(TAG, "ad failed to show: " + e.getMessage());
                reload.run();
            }
        };
    }

    // ---- banner ------------------------------------------------------------------------------------

    /** A slot for the bottom of Models, Settings and Guide. Empty (0 px) until an ad has loaded. */
    View bannerSlot() {
        if (bannerSlot == null) {
            bannerSlot = new FrameLayout(a);
            bannerSlot.setVisibility(View.GONE);
        }
        if (bannerSlot.getParent() instanceof ViewGroup) ((ViewGroup) bannerSlot.getParent()).removeView(bannerSlot);
        attachBannerIfNeeded();
        return bannerSlot;
    }

    private void attachBannerIfNeeded() {
        if (bannerSlot == null) return;
        if (!canShow()) {
            if (adFree()) hideBanner();
            return;
        }
        if (banner == null) {
            banner = new AdView(a);
            banner.setAdUnitId(BuildConfig.AD_BANNER);
            float density = a.getResources().getDisplayMetrics().density;
            int widthDp = (int) (a.getResources().getDisplayMetrics().widthPixels / density);
            banner.setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(a, widthDp));
            banner.setAdListener(new AdListener() {
                @Override
                public void onAdLoaded() {
                    bannerLoaded = true;
                    if (bannerSlot != null && !adFree()) bannerSlot.setVisibility(View.VISIBLE);
                }

                @Override
                public void onAdFailedToLoad(LoadAdError e) {
                    bannerLoaded = false;
                    if (bannerSlot != null) bannerSlot.setVisibility(View.GONE);
                    Log.i(TAG, "banner not loaded: " + e.getMessage());
                }
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2);
            lp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
            bannerSlot.addView(banner, lp);
            banner.loadAd(request());
        } else if (bannerLoaded) {
            bannerSlot.setVisibility(View.VISIBLE);
        }
    }

    private void hideBanner() {
        if (bannerSlot != null) bannerSlot.setVisibility(View.GONE);
        if (banner != null) {
            banner.destroy();
            if (banner.getParent() instanceof ViewGroup) ((ViewGroup) banner.getParent()).removeView(banner);
            banner = null;
            bannerLoaded = false;
        }
    }

    /** Small helper so this class does not depend on the ui package's toast wrapper. */
    private static final class Ui {
        static void toastSafe(Activity a, String msg) {
            a.runOnUiThread(() -> android.widget.Toast.makeText(a, msg, android.widget.Toast.LENGTH_LONG).show());
        }
    }
}
