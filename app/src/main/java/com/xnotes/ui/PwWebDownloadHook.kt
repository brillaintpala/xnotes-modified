package com.xnotes.ui

import android.webkit.WebView

/** Intercepts WebView blob/data downloads and streams them through the app's own Downloads store. */
internal fun installPwWebDownloadHook(webView: WebView) {
    webView.evaluateJavascript(
        """
        (function() {
          if (window.__notepadPwDownloadHookInstalled) return;
          const api = window.NotepadPwDownloads;
          if (!api) return;
          window.__notepadPwDownloadHookInstalled = true;

          function base64(bytes) {
            let binary = '';
            const step = 0x8000;
            for (let i = 0; i < bytes.length; i += step) {
              binary += String.fromCharCode.apply(null, bytes.subarray(i, Math.min(i + step, bytes.length)));
            }
            return btoa(binary);
          }

          const heldObjectUrls = new Set();
          const pendingRevocations = new Set();
          const objectUrlBlobs = new Map();
          const nativeCreateObjectURL = URL.createObjectURL.bind(URL);
          const nativeRevokeObjectURL = URL.revokeObjectURL.bind(URL);
          URL.createObjectURL = function(object) {
            const url = nativeCreateObjectURL(object);
            if (object instanceof Blob) {
              objectUrlBlobs.set(url, object);
              while (objectUrlBlobs.size > 64) objectUrlBlobs.delete(objectUrlBlobs.keys().next().value);
            }
            return url;
          };
          URL.revokeObjectURL = function(url) {
            if (heldObjectUrls.has(url)) {
              pendingRevocations.add(url);
              return;
            }
            objectUrlBlobs.delete(url);
            nativeRevokeObjectURL(url);
          };

          function loadBlob(href) {
            const isBlobUrl = typeof href === 'string' && href.startsWith('blob:');
            if (isBlobUrl) heldObjectUrls.add(href);
            const directBlob = isBlobUrl ? objectUrlBlobs.get(href) : null;
            const fetched = directBlob
              ? Promise.resolve(directBlob)
              : fetch(href).then(function(response) {
                  if (!response.ok) throw new Error('Download request failed: HTTP ' + response.status);
                  return response.blob();
                }).catch(function(fetchError) {
                  if (!isBlobUrl) throw fetchError;
                  return new Promise(function(resolve, reject) {
                    const xhr = new XMLHttpRequest();
                    xhr.open('GET', href, true);
                    xhr.responseType = 'blob';
                    xhr.onload = function() {
                      if ((xhr.status >= 200 && xhr.status < 300) || (xhr.status === 0 && xhr.response && xhr.response.size > 0)) resolve(xhr.response);
                      else reject(new Error('Blob download failed: HTTP ' + xhr.status));
                    };
                    xhr.onerror = function() { reject(fetchError); };
                    xhr.send();
                  });
                });
            return fetched.finally(function() {
              if (isBlobUrl) {
                heldObjectUrls.delete(href);
                if (pendingRevocations.delete(href)) {
                  objectUrlBlobs.delete(href);
                  nativeRevokeObjectURL(href);
                }
              }
            });
          }

          function saveBlob(blob, name, existingId) {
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

          window.__notepadPwDownload = function(href, name, mime, existingId) {
            if (typeof href === 'string' && /^https?:/i.test(href)) {
              return api.enqueueUrl(href, name || '', mime || '', document.location.href, navigator.userAgent);
            }
            const downloadId = existingId || api.begin(name || 'pw-download.bin', mime || 'application/octet-stream');
            if (!downloadId) return Promise.resolve(false);
            return loadBlob(href).then(function(blob) {
              if (!blob.type && mime) blob = new Blob([blob], {type: mime});
              return saveBlob(blob, name || 'pw-download.bin', downloadId);
            }).catch(function(error) {
              api.fail(downloadId, String(error));
              console.warn('Notepad in-app download failed', error);
              return false;
            });
          };

          document.addEventListener('click', function(event) {
            const target = event.target;
            const anchor = target && target.closest ? target.closest('a[download]') : null;
            if (!anchor) return;
            const href = anchor.href || '';
            if (!href.startsWith('blob:') && !href.startsWith('data:') && !/^https?:/i.test(href)) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            window.__notepadPwDownload(href, anchor.download, anchor.type || 'application/octet-stream');
          }, true);

          function looksLikeDownload(url) {
            try {
              const parsed = new URL(url, document.location.href);
              return /\.(pdf|epub|djvu|zip|rar|7z|mp4|mkv|mp3|docx?|pptx?|xlsx?)$/i.test(parsed.pathname) ||
                /(?:download|attachment)=/i.test(parsed.search);
            } catch (_) { return false; }
          }

          window.open = function(url) {
            if (typeof url === 'string' && (url.startsWith('blob:') || url.startsWith('data:'))) {
              window.__notepadPwDownload(url, 'pw-download.bin', 'application/octet-stream');
            } else if (typeof url === 'string' && /^https?:/i.test(url) && looksLikeDownload(url)) {
              window.__notepadPwDownload(url, '', 'application/octet-stream');
            }
            // This embedded browser is intentionally single-page: never spawn an external tab/window.
            return null;
          };
        })();
        """.trimIndent(),
        null,
    )
}

/** Start a WebView blob/data download against a manager session created by the native callback. */
internal fun startPwBlobDownload(webView: WebView, url: String, fileName: String, mimeType: String, downloadId: String) {
    installPwWebDownloadHook(webView)
    val js = """
        (function retryPwDownload(attempt) {
          if (typeof window.__notepadPwDownload === 'function') {
            window.__notepadPwDownload(
              ${org.json.JSONObject.quote(url)},
              ${org.json.JSONObject.quote(fileName)},
              ${org.json.JSONObject.quote(mimeType)},
              ${org.json.JSONObject.quote(downloadId)}
            );
          } else if (attempt > 0) {
            setTimeout(function() { retryPwDownload(attempt - 1); }, 100);
          } else if (window.NotepadPwDownloads) {
            window.NotepadPwDownloads.fail(${org.json.JSONObject.quote(downloadId)}, 'PW download handler did not initialize');
          }
        })(20);
    """.trimIndent()
    webView.evaluateJavascript(js, null)
}
