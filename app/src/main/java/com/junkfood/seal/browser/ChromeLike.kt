package com.junkfood.seal.browser

// Modified for the Trawl project, 2026-12-24: moved here from Seal Plus's cookie page (WebViewPage.kt),
// so that every page of Trawl's browser can be signed in to.

import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.junkfood.seal.util.TrawlLog

// =============================================================================
// WHY FACEBOOK / INSTAGRAM LOGIN PAGES SHOWED A BLANK PAGE
// =============================================================================
//
// Problem had TWO independent layers — both must be fixed:
//
// LAYER 1 — HTTP request header (server-side check, happens BEFORE any HTML is sent):
//   Android WebView sends:  Sec-CH-UA: "Android WebView";v="136"
//   Real Chrome sends:      Sec-CH-UA: "Google Chrome";v="136"
//   Meta's servers see "Android WebView" and return an empty page — no HTML, no JS,
//   nothing — before our browser even receives anything to render.
//   Fix: WebSettingsCompat.setUserAgentMetadata() (official AndroidX WebKit API) —
//        replaces "Android WebView" with "Google Chrome" in ALL outgoing headers.
//
// LAYER 2 — JavaScript client-side fingerprint (checked by Meta's React login app):
//   Android WebView does not expose window.chrome (real Chrome does).
//   Meta's React login code checks window.chrome.runtime.connect before
//   mounting the login form. If absent → React renders an empty root → blank page.
//   Also: navigator.userAgentData.brands reports "Android WebView" on the JS side.
//   Fix: addDocumentStartJavaScript() injects our shim BEFORE any page JS runs.
//        Fallback: evaluateJavascript() in onPageStarted for older WebViews.
//
// LAYER 1 is the primary cause (server returns nothing).
// LAYER 2 must also be fixed or the login form still won't render even after
// the server serves content.
// =============================================================================

/** Makes a page's browser look the same in every place a sign-in form checks. */
internal object ChromeLike {
    /** Before the first page loads. */
    fun attach(view: WebView) {
        brand(view)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(view, ANTI_DETECTION_SCRIPT, setOf("*"))
    }

    /** The Sec-CH-UA header, which no script can change. */
    fun brand(view: WebView, mobile: Boolean = true) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
        runCatching {
                val now = WebSettingsCompat.getUserAgentMetadata(view.settings)
                val brands =
                    now.brandVersionList.map {
                        if (it.brand != "Android WebView") it
                        else
                            UserAgentMetadata.BrandVersion.Builder()
                                .setBrand("Google Chrome")
                                .setMajorVersion(it.majorVersion)
                                .setFullVersion(it.fullVersion.ifEmpty { it.majorVersion })
                                .build()
                    }
                if (brands.isEmpty()) return
                WebSettingsCompat.setUserAgentMetadata(
                    view.settings,
                    UserAgentMetadata.Builder(now).setBrandVersionList(brands).setMobile(mobile).build(),
                )
            }
            .onFailure { TrawlLog.w("Browser: brand not set - ${it.message}") }
    }
}

private val ANTI_DETECTION_SCRIPT = """
(function() {
  'use strict';
  try {

    // ------------------------------------------------------------------
    // 1. window.chrome — Meta checks for this object before showing the
    //    login form. Android WebView omits it; real Chrome always has it.
    // ------------------------------------------------------------------
    if (typeof window.chrome === 'undefined' || window.chrome === null) {
      var chromeDef = {
        app: {
          isInstalled: false,
          InstallState: { DISABLED:'disabled', INSTALLED:'installed', NOT_INSTALLED:'not_installed' },
          RunningState: { CANNOT_RUN:'cannot_run', READY_TO_RUN:'ready_to_run', RUNNING:'running' }
        },
        runtime: {
          connect: function() {
            return {
              postMessage: function() {},
              disconnect: function() {},
              onMessage: { addListener: function() {}, removeListener: function() {} },
              onDisconnect: { addListener: function() {}, removeListener: function() {} }
            };
          },
          sendMessage: function() {},
          onMessage: {
            addListener: function() {},
            removeListener: function() {},
            hasListener: function() { return false; }
          },
          onConnect: { addListener: function() {}, removeListener: function() {} },
          onConnectExternal: { addListener: function() {}, removeListener: function() {} },
          id: undefined
        },
        loadTimes: function() {
          return {
            requestTime:0, startLoadTime:0, commitLoadTime:0,
            finishDocumentLoadTime:0, finishLoadTime:0,
            firstPaintTime:0, firstPaintAfterLoadTime:0,
            navigationType:'Other', wasFetchedViaSpdy:false,
            wasNpnNegotiated:false, npnNegotiatedProtocol:'',
            wasAlternateProtocolAvailable:false, connectionInfo:'unknown'
          };
        },
        csi: function() {
          return { startE: Date.now(), onloadT: Date.now(), pageT: 0, tran: 15 };
        }
      };
      try {
        Object.defineProperty(window, 'chrome', {
          value: chromeDef, writable: true, enumerable: true, configurable: true
        });
      } catch(e) { window.chrome = chromeDef; }
    }

    // ------------------------------------------------------------------
    // 2. navigator.webdriver — must be false/undefined, not true.
    //    Automation / headless browsers set this to true.
    // ------------------------------------------------------------------
    try {
      Object.defineProperty(navigator, 'webdriver', {
        get: function() { return false; }, configurable: true
      });
    } catch(e) {}

    // ------------------------------------------------------------------
    // 3. navigator.userAgentData.brands — JS mirror of the Sec-CH-UA header.
    //    WebView reports "Android WebView"; we patch it to "Google Chrome".
    //    This is a JS-side fallback; the primary fix is setUserAgentMetadata()
    //    which changes the actual HTTP header natively.
    // ------------------------------------------------------------------
    try {
      if (navigator.userAgentData && navigator.userAgentData.brands) {
        var brands = navigator.userAgentData.brands;
        var hasChrome = false;
        var webViewFound = false;
        var chromiumVer = '136';
        for (var i = 0; i < brands.length; i++) {
          if (brands[i].brand === 'Google Chrome')  { hasChrome = true; }
          if (brands[i].brand === 'Chromium')        { chromiumVer = brands[i].version; }
          if (brands[i].brand === 'Android WebView') { webViewFound = true; chromiumVer = brands[i].version; }
        }
        if (!hasChrome || webViewFound) {
          var newBrands = [
            { brand: 'Not/A)Brand',    version: '8'           },
            { brand: 'Chromium',       version: chromiumVer   },
            { brand: 'Google Chrome',  version: chromiumVer   }
          ];
          var patchedUAData = {
            brands: newBrands,
            mobile: true,
            platform: 'Android',
            getHighEntropyValues: function(hints) {
              return Promise.resolve({
                brands: newBrands,
                mobile: true,
                platform: 'Android',
                architecture: 'arm',
                bitness: '64',
                model: '',
                platformVersion: '14.0.0',
                uaFullVersion: chromiumVer + '.0.0.0',
                fullVersionList: newBrands.map(function(b) {
                  return { brand: b.brand, version: chromiumVer + '.0.0.0' };
                }),
                wow64: false
              });
            },
            toJSON: function() {
              return { brands: newBrands, mobile: true, platform: 'Android' };
            }
          };
          try {
            Object.defineProperty(navigator, 'userAgentData', {
              value: patchedUAData, writable: true, configurable: true
            });
          } catch(e2) { /* native setUserAgentMetadata already handled it */ }
        }
      }
    } catch(e) {}

    // ------------------------------------------------------------------
    // 4. navigator.languages — empty array signals a non-browser environment.
    // ------------------------------------------------------------------
    try {
      if (!navigator.languages || navigator.languages.length === 0) {
        Object.defineProperty(navigator, 'languages', {
          get: function() { return ['en-US', 'en']; }, configurable: true
        });
      }
    } catch(e) {}

  } catch(globalErr) { /* never crash the host page */ }
})();
""".trimIndent()
