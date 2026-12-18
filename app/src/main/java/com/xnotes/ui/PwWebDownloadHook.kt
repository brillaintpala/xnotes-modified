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
          const objectUrlSources = new Map();
          const responseSources = new WeakMap();
          const blobSources = new WeakMap();

          let lastUserClickAt = 0;
          document.addEventListener('click', function() { lastUserClickAt = Date.now(); }, true);

          function enqueueHttpSource(source, name, mime, headers) {
            return api.enqueueUrl(
              source,
              name || '',
              mime || '',
              document.location.href,
              navigator.userAgent,
              JSON.stringify(headers || {})
            );
          }

          // PW commonly fetches a protected PDF, turns it into a Blob URL, then clicks that URL.
          // Queue the original HTTP request like Anna's Archive instead of fetching a blob URL later.
          if (typeof window.fetch === 'function') {
            const nativeFetch = window.fetch.bind(window);
            window.fetch = function(input, init) {
              const requestedRawUrl = typeof input === 'string' ? input : (input && input.url) || '';
              let requestedUrl = requestedRawUrl;
              try { requestedUrl = new URL(requestedRawUrl, document.location.href).toString(); } catch (_) {}
              const requestHeaders = {};
              try {
                const headers = new Headers((init && init.headers) || (input && input.headers) || {});
                headers.forEach(function(value, key) {
                  if (!/^(cookie|host|content-length|connection|accept-encoding|user-agent|origin|referer)$/i.test(key)) {
                    requestHeaders[key] = value;
                  }
                });
              } catch (_) {}
              const queuedId = Date.now() - lastUserClickAt < 5_000 && looksLikeDownload(requestedUrl)
                ? enqueueHttpSource(requestedUrl, '', 'application/pdf', requestHeaders)
                : '';
              const source = { url: requestedUrl, headers: requestHeaders, downloadId: queuedId };
              return nativeFetch(input, init).then(function(response) {
                source.url = response.url || requestedUrl;
                if (/^https?:/i.test(source.url)) responseSources.set(response, source);
                return response;
              }).catch(function(error) {
                if (!queuedId) throw error;
                const syntheticResponse = new Response(new Blob([], { type: 'application/pdf' }), {
                  status: 200,
                  headers: { 'Content-Type': 'application/pdf' },
                });
                responseSources.set(syntheticResponse, source);
                return syntheticResponse;
              });
            };
          }
          if (window.Response && Response.prototype) {
            const nativeResponseBlob = Response.prototype.blob;
            Response.prototype.blob = function() {
              const source = responseSources.get(this) || (this.url ? { url: this.url, headers: {} } : null);
              return nativeResponseBlob.call(this).then(function(blob) {
                if (source && /^https?:/i.test(source.url)) blobSources.set(blob, source);
                return blob;
              });
            };
            const nativeResponseClone = Response.prototype.clone;
            Response.prototype.clone = function() {
              const clone = nativeResponseClone.call(this);
              const source = responseSources.get(this) || (this.url ? { url: this.url, headers: {} } : null);
              if (source && /^https?:/i.test(source.url)) responseSources.set(clone, source);
              return clone;
            };
          }
          if (window.XMLHttpRequest && XMLHttpRequest.prototype) {
            const nativeXhrOpen = XMLHttpRequest.prototype.open;
            const nativeXhrSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function(method, url) {
              this.__notepadSourceUrl = String(url || '');
              return nativeXhrOpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function() {
              this.addEventListener('load', function() {
                if (this.response instanceof Blob) {
                  let source = this.responseURL || this.__notepadSourceUrl || '';
                  try { source = new URL(source, document.location.href).toString(); } catch (_) {}
                  if (/^https?:/i.test(source)) blobSources.set(this.response, { url: source, headers: {} });
                }
              }, { once: true });
              return nativeXhrSend.apply(this, arguments);
            };
          }

          const nativeCreateObjectURL = URL.createObjectURL.bind(URL);
          const nativeRevokeObjectURL = URL.revokeObjectURL.bind(URL);
          URL.createObjectURL = function(object) {
            const url = nativeCreateObjectURL(object);
            if (object instanceof Blob) {
              objectUrlBlobs.set(url, object);
              const source = blobSources.get(object);
              if (source) objectUrlSources.set(url, source);
              while (objectUrlBlobs.size > 64) {
                const oldest = objectUrlBlobs.keys().next().value;
                objectUrlBlobs.delete(oldest);
                objectUrlSources.delete(oldest);
              }
            }
            return url;
          };
          URL.revokeObjectURL = function(url) {
            if (heldObjectUrls.has(url)) {
              pendingRevocations.add(url);
              return;
            }
            objectUrlBlobs.delete(url);
            objectUrlSources.delete(url);
            nativeRevokeObjectURL(url);
          };

          function loadBlob(href) {
            const isBlobUrl = typeof href === 'string' && href.startsWith('blob:');
            if (isBlobUrl) heldObjectUrls.add(href);
            const directBlob = isBlobUrl ? objectUrlBlobs.get(href) : null;
            const loaded = directBlob
              ? Promise.resolve(directBlob)
              : isBlobUrl
                ? Promise.reject(new Error('PW Blob is not available in this page context; reload the page and retry'))
                : fetch(href).then(function(response) {
                    if (!response.ok) throw new Error('Download request failed: HTTP ' + response.status);
                    return response.blob();
                  });
            return loaded.finally(function() {
              if (isBlobUrl) {
                heldObjectUrls.delete(href);
                if (pendingRevocations.delete(href)) {
                  objectUrlBlobs.delete(href);
                  objectUrlSources.delete(href);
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
              return enqueueHttpSource(href, name, mime, {});
            }
            const originalHttpSource = typeof href === 'string' ? objectUrlSources.get(href) : null;
            if (originalHttpSource && /^https?:/i.test(originalHttpSource.url)) {
              return originalHttpSource.downloadId || enqueueHttpSource(
                originalHttpSource.url,
                name,
                mime,
                originalHttpSource.headers,
              );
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
              const path = parsed.pathname.toLowerCase();
              return /\.(pdf|epub|djvu|zip|rar|7z|mp4|mkv|mp3|docx?|pptx?|xlsx?)$/i.test(path) ||
                /(?:download|attachment)=/i.test(parsed.search) ||
                path.includes('/download/') || path.includes('/d3/') || path.includes('dl.php') ||
                path.includes('fast_download') || path.includes('slow_download');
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

/** Start the shared native download flow for a WebView-generated blob or data URL. */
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
