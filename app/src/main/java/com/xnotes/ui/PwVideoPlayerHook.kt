package com.xnotes.ui

import android.webkit.WebView

/** Replaces HTML5 video controls inside the PW browser with Xnotes' compact in-page controls. */
internal fun installPwVideoPlayerHook(webView: WebView) {
    webView.evaluateJavascript(
        """
        (function() {
          if (window.__xnotesVideoControlsInstalled) return;
          window.__xnotesVideoControlsInstalled = true;
          const speeds = [1, 2, 2.5, 3, 3.5, 4, 4.5];
          let currentVideo = null;
          let overlay = null;
          let playButton = null;
          let speedSelect = null;
          let speedReadout = null;

          function makeButton(label, aria, action) {
            const button = document.createElement('button');
            button.type = 'button';
            button.textContent = label;
            button.setAttribute('aria-label', aria);
            button.style.cssText = 'height:40px;min-width:38px;padding:0 6px;border:1px solid #ffffff55;border-radius:8px;background:#222;color:#fff;font:600 14px sans-serif;cursor:pointer;touch-action:manipulation;';
            button.addEventListener('click', function(event) {
              event.preventDefault();
              event.stopPropagation();
              if (currentVideo) action(currentVideo);
            });
            return button;
          }

          function updateSpeedReadout(video) {
            if (speedReadout && video) speedReadout.textContent = Number(video.playbackRate).toFixed(1) + 'x';
          }

          function changeSpeed(video, delta) {
            const next = Math.max(0.2, Math.round((Number(video.playbackRate) + delta) * 10) / 10);
            video.playbackRate = next;
            updateSpeedReadout(video);
          }

          function ensureOverlay() {
            if (overlay) return;
            overlay = document.createElement('div');
            overlay.setAttribute('role', 'group');
            overlay.setAttribute('aria-label', 'Xnotes video controls');
            overlay.style.cssText = 'position:fixed;z-index:2147483647;display:none;align-items:center;justify-content:center;flex-wrap:wrap;gap:4px;padding:5px 6px;box-sizing:border-box;border-radius:12px;background:rgba(0,0,0,.78);box-shadow:0 2px 12px #0008;pointer-events:auto;';
            overlay.addEventListener('pointerdown', function(event) { event.stopPropagation(); });
            overlay.appendChild(makeButton('−10', 'Back 10 seconds', function(video) {
              video.currentTime = Math.max(0, video.currentTime - 10);
            }));
            playButton = makeButton('▶', 'Play video', function(video) {
              if (video.paused || video.ended) video.play().catch(function() {});
              else video.pause();
              updatePlayButton();
            });
            overlay.appendChild(playButton);
            overlay.appendChild(makeButton('+10', 'Forward 10 seconds', function(video) {
              const end = Number.isFinite(video.duration) ? video.duration : video.currentTime + 10;
              video.currentTime = Math.min(end, video.currentTime + 10);
            }));
            const slowerButton = makeButton('▼', 'Decrease playback speed by 0.2x', function(video) { changeSpeed(video, -0.2); });
            slowerButton.style.minWidth = '32px';
            slowerButton.style.padding = '0 5px';
            overlay.appendChild(slowerButton);
            speedSelect = document.createElement('select');
            speedSelect.setAttribute('aria-label', 'Playback speed');
            speedSelect.style.cssText = 'height:40px;min-width:62px;padding:0 4px;border:1px solid #ffffff55;border-radius:8px;background:#222;color:#fff;font:600 12px sans-serif;';
            speeds.forEach(function(speed) {
              const option = document.createElement('option');
              option.value = String(speed);
              option.textContent = String(speed) + 'x';
              speedSelect.appendChild(option);
            });
            speedSelect.value = '1';
            speedSelect.addEventListener('change', function(event) {
              event.stopPropagation();
              if (currentVideo) {
                currentVideo.playbackRate = Number(speedSelect.value);
                updateSpeedReadout(currentVideo);
              }
            });
            const fasterButton = makeButton('▲', 'Increase playback speed by 0.2x', function(video) { changeSpeed(video, 0.2); });
            fasterButton.style.minWidth = '32px';
            fasterButton.style.padding = '0 5px';
            overlay.appendChild(fasterButton);
            overlay.appendChild(speedSelect);
            const downloadButton = makeButton('↓', 'Download current video to selected folder', function(video) {
              const source = video.currentSrc || video.src;
              if (!source || typeof window.__notepadPwDownload !== 'function') {
                if (window.NotepadPwDownloads) window.NotepadPwDownloads.recordFailure('PW video', 'Could not access this video download from the page.');
                return;
              }
              window.__notepadPwDownload(source, '', 'application/octet-stream');
            });
            downloadButton.style.minWidth = '32px';
            downloadButton.style.padding = '0 5px';
            overlay.appendChild(downloadButton);
            speedReadout = document.createElement('span');
            speedReadout.setAttribute('aria-label', 'Current playback speed');
            speedReadout.style.cssText = 'min-width:38px;color:#fff;font:600 12px sans-serif;text-align:center;';
            overlay.appendChild(speedReadout);
            (document.body || document.documentElement).appendChild(overlay);
          }

          function updatePlayButton() {
            if (!playButton || !currentVideo) return;
            const paused = currentVideo.paused || currentVideo.ended;
            playButton.textContent = paused ? '▶' : 'Ⅱ';
            playButton.setAttribute('aria-label', paused ? 'Play video' : 'Pause video');
          }

          function showVideo(video) {
            if (!video) return;
            ensureOverlay();
            currentVideo = video;
            video.controls = false;
            video.setAttribute('playsinline', '');
            if (speeds.includes(video.playbackRate)) speedSelect.value = String(video.playbackRate);
            updateSpeedReadout(video);
            updatePlayButton();
            positionOverlay();
          }

          function positionOverlay() {
            if (!overlay || !currentVideo || !currentVideo.isConnected) {
              if (overlay) overlay.style.display = 'none';
              return;
            }
            const rect = currentVideo.getBoundingClientRect();
            if (rect.width < 120 || rect.height < 60 || rect.bottom < 0 || rect.top > window.innerHeight) {
              overlay.style.display = 'none';
              return;
            }
            const width = Math.min(rect.width, window.innerWidth - 16);
            const left = Math.max(8, Math.min(rect.left + (rect.width - width) / 2, window.innerWidth - width - 8));
            const top = Math.max(8, Math.min(rect.bottom - 58, window.innerHeight - 58));
            overlay.style.left = left + 'px';
            overlay.style.top = top + 'px';
            overlay.style.width = width + 'px';
            overlay.style.display = 'flex';
          }

          function wireVideo(video) {
            if (video.__xnotesControlsReady) return;
            video.__xnotesControlsReady = true;
            // Preserve a site's start controls until playback begins; showVideo swaps them out
            // only after the page or the user has actually activated this video.
            video.addEventListener('play', function() { showVideo(video); updatePlayButton(); });
            video.addEventListener('pause', function() { if (currentVideo === video) updatePlayButton(); });
            video.addEventListener('ended', function() { if (currentVideo === video) updatePlayButton(); });
            video.addEventListener('ratechange', function() {
              if (currentVideo === video && speedSelect) {
                if (speeds.includes(video.playbackRate)) speedSelect.value = String(video.playbackRate);
                updateSpeedReadout(video);
              }
            });
            video.addEventListener('click', function() { showVideo(video); });
            video.addEventListener('loadedmetadata', function() {
              if (!video.paused) showVideo(video);
            });
            if (!video.paused) showVideo(video);
          }

          function scan(root) {
            if (!root) return;
            if (root.matches && root.matches('video')) wireVideo(root);
            if (root.querySelectorAll) root.querySelectorAll('video').forEach(wireVideo);
          }

          function start() {
            scan(document);
            new MutationObserver(function(records) {
              records.forEach(function(record) {
                record.addedNodes.forEach(function(node) { if (node.nodeType === 1) scan(node); });
              });
            }).observe(document.documentElement, {childList: true, subtree: true});
            window.addEventListener('resize', positionOverlay, {passive: true});
            window.addEventListener('scroll', positionOverlay, {passive: true});
            setInterval(positionOverlay, 400);
          }

          if (document.body) start();
          else document.addEventListener('DOMContentLoaded', start, {once: true});
        })();
        """.trimIndent(),
        null,
    )
}
