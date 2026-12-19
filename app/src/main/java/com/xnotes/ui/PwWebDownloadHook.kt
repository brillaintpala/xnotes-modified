package com.xnotes.ui

import android.webkit.WebView

/** Routes PW's ordinary HTTP downloads through the same native queue as Anna's Archive. */
internal fun installPwWebDownloadHook(webView: WebView) {
    webView.evaluateJavascript(
        """
        (function() {
          if (window.__notepadPwDownloadHookInstalled) return;
          const api = window.NotepadPwDownloads;
          if (!api) return;
          window.__notepadPwDownloadHookInstalled = true;

          function looksLikeDownload(url) {
            try {
              const parsed = new URL(url, document.location.href);
              const path = parsed.pathname.toLowerCase();
              return /\\.(pdf|epub|djvu|zip|rar|7z|mp4|mkv|mp3|docx?|pptx?|xlsx?)$/i.test(path) ||
                /(?:download|attachment)=/i.test(parsed.search) ||
                path.includes('/download/') || path.includes('/d3/') || path.includes('dl.php') ||
                path.includes('fast_download') || path.includes('slow_download');
            } catch (_) { return false; }
          }

          function enqueueHttp(url, name, mime) {
            return api.enqueueUrl(
              url,
              name || '',
              mime || '',
              document.location.href,
              navigator.userAgent,
              '{}'
            );
          }

          // Keep direct Blob references while the page still owns them. This handles downloads
          // that PW has already materialized without refetching a short-lived blob: URL.
          const blobByObjectUrl = new Map();
          const heldUrls = new Set();
          const pendingRevokes = new Set();
          const nativeCreate = URL.createObjectURL.bind(URL);
          const nativeRevoke = URL.revokeObjectURL.bind(URL);
          URL.createObjectURL = function(value) {
            const url = nativeCreate(value);
            if (value instanceof Blob) {
              blobByObjectUrl.set(url, value);
              while (blobByObjectUrl.size > 48) blobByObjectUrl.delete(blobByObjectUrl.keys().next().value);
            }
            return url;
          };
          URL.revokeObjectURL = function(url) {
            if (heldUrls.has(url)) {
              pendingRevokes.add(url);
              return;
            }
            blobByObjectUrl.delete(url);
            nativeRevoke(url);
          };

          function loadBlob(href) {
            if (typeof href === 'string' && href.startsWith('blob:')) {
              heldUrls.add(href);
              const blob = blobByObjectUrl.get(href);
              // A PW page may have created its object URL before our injected hook ran. Fetching
              // the still-live blob URL works in that case and avoids losing the download.
              const source = blob ? Promise.resolve(blob) : fetch(href).then(function(response) {
                if (!response.ok) throw new Error('PW temporary download expired; retry the download');
                return response.blob();
              });
              return source.finally(function() {
                heldUrls.delete(href);
                if (pendingRevokes.delete(href)) {
                  blobByObjectUrl.delete(href);
                  nativeRevoke(href);
                }
              });
            }
            if (typeof href === 'string' && href.startsWith('data:')) {
              return fetch(href).then(function(response) {
                if (!response.ok) throw new Error('Data download could not be read');
                return response.blob();
              });
            }
            return Promise.reject(new Error('This PW download is not a direct web link'));
          }

          function base64(bytes) {
            let binary = '';
            const step = 0x8000;
            for (let i = 0; i < bytes.length; i += step) {
              binary += String.fromCharCode.apply(null, bytes.subarray(i, Math.min(i + step, bytes.length)));
            }
            return btoa(binary);
          }

          function streamBlob(blob, name, existingId) {
            const id = existingId || api.begin(name || 'pw-download.bin', blob.type || 'application/octet-stream');
            if (!id) return Promise.reject(new Error('Could not create an in-app download'));
            const reader = blob.stream().getReader();
            function pump() {
              return reader.read().then(function(part) {
                if (part.done) {
                  if (!api.finish(id)) throw new Error('Could not finish the in-app download');
                  return true;
                }
                if (!api.write(id, base64(part.value))) {
                  api.fail(id, 'Could not write a downloaded chunk');
                  throw new Error('Could not write a downloaded chunk');
                }
                return pump();
              });
            }
            return pump().catch(function(error) {
              api.fail(id, String(error));
              throw error;
            });
          }

          window.__notepadPwDownload = function(href, name, mime) {
            if (typeof href === 'string' && /^https?:/i.test(href)) {
              return enqueueHttp(href, name, mime);
            }
            const id = api.begin(name || 'pw-download.bin', mime || 'application/octet-stream');
            if (!id) return Promise.resolve(false);
            return loadBlob(href).then(function(blob) {
              if (!blob.type && mime) blob = new Blob([blob], {type: mime});
              return streamBlob(blob, name || 'pw-download.bin', id);
            }).catch(function(error) {
              api.fail(id, String(error));
              console.warn('Notepad PW download failed', error);
              return false;
            });
          };

          document.addEventListener('click', function(event) {
            const target = event.target;
            const anchor = target && target.closest ? target.closest('a') : null;
            if (!anchor) return;
            const href = anchor.href || '';
            const blobLike = href.startsWith('blob:') || href.startsWith('data:');
            const explicitDownload = anchor.hasAttribute('download');
            const downloadPopup = anchor.target === '_blank' && looksLikeDownload(href);
            if (!blobLike && !explicitDownload && !downloadPopup && !looksLikeDownload(href)) return;
            if (!blobLike && !/^https?:/i.test(href)) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            window.__notepadPwDownload(href, anchor.download || '', anchor.type || (looksLikeDownload(href) ? 'application/pdf' : ''));
          }, true);

          // Some PW download buttons submit a form (often POST), which a native GET downloader
          // cannot reproduce. Fetch it inside the authenticated WebView session and stream the
          // resulting file through the same chunked native sink used for Blob URLs.
          document.addEventListener('submit', function(event) {
            const form = event.target;
            if (!form || !form.action) return;
            const action = new URL(form.action, document.location.href).toString();
            const submitter = event.submitter;
            const buttonLabel = [submitter && submitter.textContent, submitter && submitter.value, form.getAttribute('aria-label')]
              .filter(Boolean).join(' ');
            const formDownload = form.hasAttribute('download') || form.target === '_blank' ||
              looksLikeDownload(action) || /\b(download|save file)\b/i.test(buttonLabel);
            if (!formDownload || !/^https?:/i.test(action)) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            const method = (form.method || 'GET').toUpperCase();
            if (method === 'GET') {
              const params = new URLSearchParams(new FormData(form));
              const url = new URL(action);
              params.forEach(function(value, key) { url.searchParams.append(key, value); });
              window.__notepadPwDownload(url.toString(), '', 'application/octet-stream');
              return;
            }
            fetch(action, {method: method, body: new FormData(form), credentials: 'include'})
              .then(function(response) {
                if (!response.ok) throw new Error('PW download returned HTTP ' + response.status);
                const disposition = response.headers.get('content-disposition') || '';
                const filename = disposition.match(/filename\*?=(?:UTF-8'')?"?([^";]+)/i);
                const name = filename ? decodeURIComponent(filename[1].replace(/"/g, '').trim()) : 'pw-download.bin';
                return response.blob().then(function(blob) { return streamBlob(blob, name, null).then(function() { return true; }); });
              })
              .catch(function(error) {
                api.recordFailure('PW form download', String(error));
                console.warn('Notepad PW form download failed', error);
              });
          }, true);

          window.open = function(url) {
            if (typeof url === 'string' && (url.startsWith('blob:') || url.startsWith('data:'))) {
              window.__notepadPwDownload(url, 'pw-download.bin', 'application/octet-stream');
            } else if (typeof url === 'string' && /^https?:/i.test(url) && looksLikeDownload(url)) {
              window.__notepadPwDownload(url, '', 'application/pdf');
            }
            // The embedded PW browser intentionally stays in one page; downloads are queued above.
            return null;
          };
        })();
        """.trimIndent(),
        null,
    )
}

/** Dispatch a WebView-reported Blob/data download into the same in-app download manager. */
internal fun startPwBlobDownload(webView: WebView, url: String, fileName: String, mimeType: String) {
    installPwWebDownloadHook(webView)
    val js = """
        (function retryPwDownload(attempt) {
          if (typeof window.__notepadPwDownload === 'function') {
            window.__notepadPwDownload(
              ${org.json.JSONObject.quote(url)},
              ${org.json.JSONObject.quote(fileName)},
              ${org.json.JSONObject.quote(mimeType)}
            );
          } else if (attempt > 0) {
            setTimeout(function() { retryPwDownload(attempt - 1); }, 100);
          } else if (window.NotepadPwDownloads) {
            window.NotepadPwDownloads.recordFailure(
              ${org.json.JSONObject.quote(fileName)},
              'PW download handler did not initialize'
            );
          }
        })(20);
    """.trimIndent()
    webView.evaluateJavascript(js, null)
}
