package com.desflyer.inms;

import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.WebView;

import androidx.activity.OnBackPressedCallback;

import com.getcapacitor.BridgeActivity;

/**
 * Android shell for the server-rendered DesFlyer-INMS Flask application.
 *
 * The WebView loads the live site (see capacitor.config.ts -> server.url).
 * Three things the plain WebView does not do by itself are handled here:
 *
 *   1. Session cookies - the Flask login session must survive app restarts.
 *   2. File downloads - report PDFs and uploaded documents are served with
 *      Content-Disposition: attachment. A normal WebView ignores those, so the
 *      download is handed to Android's DownloadManager *with the session
 *      cookie attached* (otherwise the server would reject it).
 *   3. Hardware back button - walk the WebView history instead of closing the
 *      app; on the first page it navigates to the app home (server.url + "/").
 */
public class MainActivity extends BridgeActivity {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Keep the Flask session cookie across app restarts.
        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(getBridge().getWebView(), true);

        installDownloadHandler(getBridge().getWebView());
        installBackButtonHandler();
    }

    /**
     * Hardware/gesture back: go back in WebView history when possible.
     * Only when there is no history left does it navigate to the home page,
     * mirroring the web-side behaviour of "history.length > 1 ? back() : replace('/')".
     * The activity is never finished by back, so the app stays open.
     */
    private void installBackButtonHandler() {
        OnBackPressedCallback backCallback = new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                WebView webView = getBridge() != null ? getBridge().getWebView() : null;
                if (webView == null) {
                    return;
                }

                if (webView.canGoBack()) {
                    webView.goBack();
                    return;
                }

                // No history left: go to the app home instead of exiting.
                String homeUrl = resolveHomeUrl();
                String current = webView.getUrl();
                if (homeUrl == null || current == null || !samePage(current, homeUrl)) {
                    if (homeUrl != null) {
                        webView.loadUrl(homeUrl);
                    }
                }
                // Already on home: consume the event and stay put.
            }
        };
        getOnBackPressedDispatcher().addCallback(this, backCallback);
    }

    /** The configured server.url (see capacitor.config.ts), with "/" appended. */
    private String resolveHomeUrl() {
        try {
            String serverUrl = getBridge() != null && getBridge().getConfig() != null
                    ? getBridge().getConfig().getServerUrl()
                    : null;
            if (serverUrl == null || serverUrl.isEmpty()) {
                return null;
            }
            return serverUrl.endsWith("/") ? serverUrl : serverUrl + "/";
        } catch (Exception ex) {
            return null;
        }
    }

    /** True when both URLs point at the same path (ignoring query/fragment). */
    private static boolean samePage(String a, String b) {
        String pa = a.replaceAll("[?#].*$", "");
        String pb = b.replaceAll("[?#].*$", "");
        if (pa.endsWith("/")) {
            pa = pa.substring(0, pa.length() - 1);
        }
        if (pb.endsWith("/")) {
            pb = pb.substring(0, pb.length() - 1);
        }
        return pa.equals(pb);
    }

    private void installDownloadHandler(WebView webView) {
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            try {
                String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);

                DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                request.setMimeType(mimeType);
                request.setTitle(fileName);
                request.setDescription("DesFlyer-INMS download");
                request.setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
                request.setAllowedOverMetered(true);
                request.setAllowedOverRoaming(false);

                // Reuse the logged-in session; the server requires it.
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null && !cookie.isEmpty()) {
                    request.addRequestHeader("Cookie", cookie);
                }
                if (userAgent != null && !userAgent.isEmpty()) {
                    request.addRequestHeader("User-Agent", userAgent);
                }

                DownloadManager manager =
                        (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (manager != null) {
                    manager.enqueue(request);
                }
            } catch (Exception ignored) {
                // Never crash the app because a download could not be started.
            }
        });
    }
}
