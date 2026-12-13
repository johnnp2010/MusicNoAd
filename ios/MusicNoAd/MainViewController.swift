import AVFoundation
import UIKit
import WebKit

final class MainViewController: UIViewController, WKNavigationDelegate {

    private var webView: WKWebView!

    private let adBlockScript = """
    (function() {
      if (window.__musicNoAdIOS) return;
      window.__musicNoAdIOS = true;

      // Keep audio running when app is backgrounded or screen locks
      try {
        Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
        Object.defineProperty(document, 'webkitHidden', { get: () => false, configurable: true });
        Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
        Object.defineProperty(document, 'webkitVisibilityState', { get: () => 'visible', configurable: true });
        ['visibilitychange', 'webkitvisibilitychange', 'pagehide', 'blur'].forEach(function(evt) {
          document.addEventListener(evt, function(e) { e.stopImmediatePropagation(); }, true);
          window.addEventListener(evt, function(e) { e.stopImmediatePropagation(); }, true);
        });
      } catch (e) {}

      // Hide promo banners, upgrade dialogs, and ad overlays
      const style = document.createElement('style');
      style.textContent = `
        ytmusic-mealbar-promo-renderer,
        ytmusic-statement-banner-renderer,
        ytmusic-you-there-renderer,
        .ytp-ad-module,
        .ytp-ad-overlay-container,
        .ytp-ad-player-overlay,
        #player-ads {
          display: none !important;
        }
      `;
      (document.head || document.documentElement).appendChild(style);

      // Auto-skip / fast-forward any ad slot
      setInterval(function() {
        try {
          const skip = document.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
          if (skip) skip.click();
          const player = document.querySelector('.html5-video-player');
          const video = document.querySelector('video');
          if (player && video && player.classList.contains('ad-showing')) {
            video.muted = true;
            if (isFinite(video.duration) && video.duration > 0) {
              video.currentTime = video.duration;
            }
          }
        } catch (e) {}
      }, 400);
    })();
    """

    private let contentRuleJSON = """
    [
      {"trigger":{"url-filter":".*doubleclick\\\\.net.*"},"action":{"type":"block"}},
      {"trigger":{"url-filter":".*googlesyndication\\\\.com.*"},"action":{"type":"block"}},
      {"trigger":{"url-filter":".*googleadservices\\\\.com.*"},"action":{"type":"block"}},
      {"trigger":{"url-filter":".*/pagead/.*"},"action":{"type":"block"}},
      {"trigger":{"url-filter":".*/api/stats/ads.*"},"action":{"type":"block"}},
      {"trigger":{"url-filter":".*/ptracking.*"},"action":{"type":"block"}}
    ]
    """

    override var preferredStatusBarStyle: UIStatusBarStyle { .lightContent }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = UIColor(red: 0.024, green: 0.043, blue: 0.078, alpha: 1.0)

        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        config.allowsPictureInPictureMediaPlayback = true

        let userScript = WKUserScript(
            source: adBlockScript,
            injectionTime: .atDocumentStart,
            forMainFrameOnly: false
        )
        config.userContentController.addUserScript(userScript)

        NotificationCenter.default.addObserver(
            self,
            selector: #selector(keepPlayingInBackground),
            name: UIApplication.didEnterBackgroundNotification,
            object: nil
        )

        webView = WKWebView(frame: .zero, configuration: config)
        webView.translatesAutoresizingMaskIntoConstraints = false
        webView.navigationDelegate = self
        webView.isOpaque = false
        webView.backgroundColor = view.backgroundColor
        webView.scrollView.backgroundColor = view.backgroundColor
        webView.allowsBackForwardNavigationGestures = true
        webView.customUserAgent =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1"

        view.addSubview(webView)
        NSLayoutConstraint.activate([
            webView.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor),
            webView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            webView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            webView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
        ])

        WKContentRuleListStore.default().compileContentRuleList(
            forIdentifier: "MusicNoAdBlockRules",
            encodedContentRuleList: contentRuleJSON
        ) { [weak self] ruleList, _ in
            DispatchQueue.main.async {
                if let ruleList = ruleList {
                    self?.webView.configuration.userContentController.add(ruleList)
                }
                if let url = URL(string: "https://music.youtube.com") {
                    self?.webView.load(URLRequest(url: url))
                }
            }
        }
    }

    @objc private func keepPlayingInBackground() {
        try? AVAudioSession.sharedInstance().setActive(true)
        let resumeJS = """
        (function() {
          const v = document.querySelector('video, audio');
          if (v && v.paused && v.currentTime > 0 && !v.ended) {
            v.play().catch(function(){});
          }
        })();
        """
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { [weak self] in
            self?.webView?.evaluateJavaScript(resumeJS, completionHandler: nil)
        }
    }

    // Keep all navigation inside the app so iOS never redirects to the App Store / official app
    func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) {
        if let url = navigationAction.request.url {
            let scheme = url.scheme?.lowercased() ?? ""
            if scheme != "http" && scheme != "https" {
                decisionHandler(.cancel)
                return
            }
        }
        decisionHandler(.allow)
    }
}
