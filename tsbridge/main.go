package main

/*
#include <jni.h>
#include <stdlib.h>

static const char* jni_get_utf(JNIEnv* env, jstring s) {
    if (!s) return NULL;
    return (*env)->GetStringUTFChars(env, s, NULL);
}

static void jni_release_utf(JNIEnv* env, jstring s, const char* c) {
    if (s && c) (*env)->ReleaseStringUTFChars(env, s, c);
}
*/
import "C"

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"runtime/debug"
	"strings"
	"sync"
	"time"
	"unsafe"

	"tailscale.com/client/local"
	_ "tailscale.com/feature/androidbin"
	"tailscale.com/ipn"
	"tailscale.com/tsnet"
)

const controlAddr = "127.0.0.1:19847"

type bridgeState struct {
	mu          sync.RWMutex
	server      *tsnet.Server
	localClient *local.Client
	httpClient  *http.Client
	httpSrv     *http.Server
	cancel      context.CancelFunc

	state     string
	loginURL  string
	selfIP    string
	hostname  string
	tailnet   string
	lastError string
	running   bool
}

var bridge = &bridgeState{
	state: "Stopped",
}

func initAndroidDNSFallback() {
	// Android apps do not have /etc/resolv.conf; provide resilient public + CN fallback DNS
	// for Go's pure-Go resolver so Tailscale controlplane & DERP bootstrap cleanly on Android.
	dnsServers := []string{"223.5.5.5:53", "119.29.29.29:53", "1.1.1.1:53", "8.8.8.8:53"}
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
			d := net.Dialer{Timeout: 2500 * time.Millisecond}
			var lastErr error
			for _, srv := range dnsServers {
				conn, err := d.DialContext(ctx, "udp", srv)
				if err == nil {
					return conn, nil
				}
				lastErr = err
			}
			return nil, lastErr
		},
	}
}

func (b *bridgeState) start(stateDir, hostname, authKey string) int {
	b.mu.Lock()
	if b.running && b.server != nil {
		b.mu.Unlock()
		return 19847
	}
	b.mu.Unlock()

	initAndroidDNSFallback()
	_ = os.MkdirAll(stateDir, 0700)
	cacheDir := filepath.Join(stateDir, "cache")
	tmpDir := filepath.Join(stateDir, "tmp")
	_ = os.MkdirAll(cacheDir, 0700)
	_ = os.MkdirAll(tmpDir, 0700)
	_ = os.Setenv("HOME", stateDir)
	_ = os.Setenv("XDG_CONFIG_HOME", stateDir)
	_ = os.Setenv("XDG_CACHE_HOME", cacheDir)
	_ = os.Setenv("TMPDIR", tmpDir)
	_ = os.Setenv("TS_NO_LOGS_NO_SUPPORT", "true")
	if cf, err := os.OpenFile(filepath.Join(stateDir, "crash.log"), os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0600); err == nil {
		_ = debug.SetCrashOutput(cf, debug.CrashOptions{})
	}
	if strings.TrimSpace(hostname) == "" {
		hostname = "flippulse-android"
	}

	ctx, cancel := context.WithCancel(context.Background())
	srv := &tsnet.Server{
		Dir:       stateDir,
		Hostname:  hostname,
		AuthKey:   strings.TrimSpace(authKey),
		Ephemeral: false,
		Logf:      func(format string, args ...any) {},
		UserLogf:  func(format string, args ...any) {},
	}

	b.mu.Lock()
	b.server = srv
	b.cancel = cancel
	b.hostname = hostname
	b.state = "Starting"
	b.loginURL = ""
	b.lastError = ""
	b.running = true
	b.mu.Unlock()

	b.ensureHTTPServer()

	go func() {
		if err := srv.Start(); err != nil {
			b.mu.Lock()
			b.state = "Error"
			b.lastError = err.Error()
			b.mu.Unlock()
			return
		}
		lc, err := srv.LocalClient()
		if err != nil {
			b.mu.Lock()
			b.state = "Error"
			b.lastError = err.Error()
			b.mu.Unlock()
			return
		}
		httpCli := srv.HTTPClient()
		httpCli.Timeout = 4500 * time.Millisecond

		b.mu.Lock()
		b.localClient = lc
		b.httpClient = httpCli
		b.mu.Unlock()

		// Watch IPN bus for auth URLs, state transitions, and Tailscale IP updates
		go b.watchIPN(ctx, lc)

		// Poll initial status quickly
		go func() {
			ticker := time.NewTicker(2 * time.Second)
			defer ticker.Stop()
			for {
				select {
				case <-ctx.Done():
					return
				case <-ticker.C:
					b.refreshStatusFromLocalClient(ctx, lc)
				}
			}
		}()
	}()

	return 19847
}

func (b *bridgeState) watchIPN(ctx context.Context, lc *local.Client) {
	for ctx.Err() == nil {
		watcher, err := lc.WatchIPNBus(ctx, ipn.NotifyInitialState)
		if err != nil {
			time.Sleep(2 * time.Second)
			continue
		}
		for {
			n, err := watcher.Next()
			if err != nil {
				break
			}
			b.mu.Lock()
			if n.State != nil {
				b.state = n.State.String()
				if *n.State == ipn.Running {
					b.loginURL = ""
					b.lastError = ""
				}
			}
			if n.BrowseToURL != nil && *n.BrowseToURL != "" {
				b.loginURL = *n.BrowseToURL
			}
			if n.ErrMessage != nil && *n.ErrMessage != "" {
				b.lastError = *n.ErrMessage
			}
			b.mu.Unlock()
		}
		_ = watcher.Close()
		time.Sleep(1500 * time.Millisecond)
	}
}

func (b *bridgeState) refreshStatusFromLocalClient(ctx context.Context, lc *local.Client) {
	cctx, cancel := context.WithTimeout(ctx, 2*time.Second)
	defer cancel()
	st, err := lc.Status(cctx)
	if err != nil || st == nil {
		return
	}
	b.mu.Lock()
	defer b.mu.Unlock()
	if st.BackendState != "" {
		b.state = st.BackendState
	}
	if st.AuthURL != "" {
		b.loginURL = st.AuthURL
	} else if st.BackendState == "Running" {
		b.loginURL = ""
	}
	if st.Self != nil {
		for _, ip := range st.Self.TailscaleIPs {
			if ip.Is4() {
				b.selfIP = ip.String()
				break
			}
		}
	}
	if st.MagicDNSSuffix != "" {
		b.tailnet = st.MagicDNSSuffix
	}
}

func (b *bridgeState) stop() {
	b.mu.Lock()
	cancel := b.cancel
	srv := b.server
	b.cancel = nil
	b.server = nil
	b.localClient = nil
	b.httpClient = nil
	b.running = false
	b.state = "Stopped"
	b.loginURL = ""
	b.selfIP = ""
	b.mu.Unlock()

	if cancel != nil {
		cancel()
	}
	if srv != nil {
		_ = srv.Close()
	}
}

func (b *bridgeState) ensureHTTPServer() {
	b.mu.Lock()
	if b.httpSrv != nil {
		b.mu.Unlock()
		return
	}
	mux := http.NewServeMux()
	mux.HandleFunc("/ts/status", b.handleStatus)
	mux.HandleFunc("/ts/fetch", b.handleFetch)
	mux.HandleFunc("/ts/discover", b.handleDiscover)
	mux.HandleFunc("/ts/relogin", b.handleRelogin)
	mux.HandleFunc("/ts/logout", b.handleLogout)

	hs := &http.Server{
		Addr:              controlAddr,
		Handler:           mux,
		ReadHeaderTimeout: 3 * time.Second,
	}
	b.httpSrv = hs
	b.mu.Unlock()

	go func() {
		_ = hs.ListenAndServe()
	}()
}

func writeJSON(w http.ResponseWriter, code int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(payload)
}

func (b *bridgeState) handleStatus(w http.ResponseWriter, r *http.Request) {
	b.mu.RLock()
	lc := b.localClient
	b.mu.RUnlock()

	peerCount := 0
	onlinePeers := 0
	if lc != nil {
		ctx, cancel := context.WithTimeout(r.Context(), 1500*time.Millisecond)
		st, err := lc.Status(ctx)
		cancel()
		if err == nil && st != nil {
			b.mu.Lock()
			if st.BackendState != "" {
				b.state = st.BackendState
			}
			if st.AuthURL != "" {
				b.loginURL = st.AuthURL
			} else if st.BackendState == "Running" {
				b.loginURL = ""
			}
			if st.Self != nil {
				for _, ip := range st.Self.TailscaleIPs {
					if ip.Is4() {
						b.selfIP = ip.String()
						break
					}
				}
			}
			if st.MagicDNSSuffix != "" {
				b.tailnet = st.MagicDNSSuffix
			}
			b.mu.Unlock()
			peerCount = len(st.Peer)
			for _, p := range st.Peer {
				if p != nil && p.Online {
					onlinePeers++
				}
			}
		}
	}

	b.mu.RLock()
	resp := map[string]any{
		"state":        b.state,
		"login_url":    b.loginURL,
		"self_ip":      b.selfIP,
		"hostname":     b.hostname,
		"tailnet":      b.tailnet,
		"peer_count":   peerCount,
		"online_peers": onlinePeers,
		"error":        b.lastError,
	}
	b.mu.RUnlock()
	writeJSON(w, http.StatusOK, resp)
}

func (b *bridgeState) handleFetch(w http.ResponseWriter, r *http.Request) {
	target := strings.TrimSpace(r.URL.Query().Get("url"))
	if target == "" {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "missing url"})
		return
	}
	if _, err := url.ParseRequestURI(target); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid url"})
		return
	}

	b.mu.RLock()
	cli := b.httpClient
	st := b.state
	b.mu.RUnlock()
	if cli == nil || st != "Running" {
		writeJSON(w, http.StatusServiceUnavailable, map[string]string{"error": "tailscale not running (" + st + ")"})
		return
	}

	ctx, cancel := context.WithTimeout(r.Context(), 4*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
		return
	}
	if auth := r.Header.Get("Authorization"); auth != "" {
		req.Header.Set("Authorization", auth)
	}

	resp, err := cli.Do(req)
	if err != nil {
		writeJSON(w, http.StatusBadGateway, map[string]string{"error": err.Error()})
		return
	}
	defer resp.Body.Close()

	body, err := io.ReadAll(io.LimitReader(resp.Body, 512*1024))
	if err != nil {
		writeJSON(w, http.StatusBadGateway, map[string]string{"error": err.Error()})
		return
	}
	w.Header().Set("Content-Type", resp.Header.Get("Content-Type"))
	w.WriteHeader(resp.StatusCode)
	_, _ = w.Write(body)
}

type discoveredPeer struct {
	Name         string  `json:"name"`
	DNSName      string  `json:"dns_name"`
	IP           string  `json:"ip"`
	OS           string  `json:"os"`
	Online       bool    `json:"online"`
	HasFlipPulse bool    `json:"has_flippulse"`
	HostName     string  `json:"host_name,omitempty"`
	LanIP        string  `json:"lan_ip,omitempty"`
	RamPct       float64 `json:"ram_pct,omitempty"`
	CpuPct       float64 `json:"cpu_pct,omitempty"`
	ActiveAI     int     `json:"active_ai,omitempty"`
}

func (b *bridgeState) handleDiscover(w http.ResponseWriter, r *http.Request) {
	b.mu.RLock()
	lc := b.localClient
	cli := b.httpClient
	stName := b.state
	b.mu.RUnlock()
	if lc == nil || cli == nil || stName != "Running" {
		writeJSON(w, http.StatusOK, map[string]any{
			"state": stName,
			"peers": []discoveredPeer{},
		})
		return
	}

	port := strings.TrimSpace(r.URL.Query().Get("port"))
	if port == "" {
		port = "9847"
	}

	ctx, cancel := context.WithTimeout(r.Context(), 5*time.Second)
	defer cancel()
	st, err := lc.Status(ctx)
	if err != nil || st == nil {
		writeJSON(w, http.StatusOK, map[string]any{"state": stName, "peers": []discoveredPeer{}})
		return
	}

	var candidates []discoveredPeer
	for _, p := range st.Peer {
		if p == nil {
			continue
		}
		var ip4 string
		for _, ip := range p.TailscaleIPs {
			if ip.Is4() {
				ip4 = ip.String()
				break
			}
		}
		if ip4 == "" {
			continue
		}
		osLower := strings.ToLower(p.OS)
		// Skip phones/tablets during computer sniffing unless online & probed
		name := p.HostName
		if name == "" {
			name = strings.Split(p.DNSName, ".")[0]
		}
		candidates = append(candidates, discoveredPeer{
			Name:    name,
			DNSName: strings.TrimSuffix(p.DNSName, "."),
			IP:      ip4,
			OS:      osLower,
			Online:  p.Online,
		})
	}

	var wg sync.WaitGroup
	sem := make(chan struct{}, 16)
	for i := range candidates {
		// Probe online desktop/server peers (macOS, linux, windows, or unknown)
		osL := candidates[i].OS
		if !candidates[i].Online || osL == "ios" || osL == "android" {
			continue
		}
		wg.Add(1)
		go func(idx int) {
			defer wg.Done()
			sem <- struct{}{}
			defer func() { <-sem }()

			pctx, pcancel := context.WithTimeout(ctx, 2500*time.Millisecond)
			defer pcancel()
			endpoint := fmt.Sprintf("http://%s:%s/api/status", candidates[idx].IP, port)
			req, err := http.NewRequestWithContext(pctx, http.MethodGet, endpoint, nil)
			if err != nil {
				return
			}
			resp, err := cli.Do(req)
			if err != nil {
				return
			}
			defer resp.Body.Close()
			if resp.StatusCode < 200 || resp.StatusCode >= 300 {
				return
			}
			raw, err := io.ReadAll(io.LimitReader(resp.Body, 128*1024))
			if err != nil {
				return
			}
			var parsed struct {
				Host struct {
					Name  string `json:"name"`
					LanIP string `json:"lan_ip"`
				} `json:"host"`
				Memory struct {
					UsedPercent float64 `json:"used_percent"`
				} `json:"memory"`
				CPU struct {
					UsagePercent float64 `json:"usage_percent"`
				} `json:"cpu"`
				Summary struct {
					AgentsActive int `json:"agents_active"`
				} `json:"summary"`
			}
			if json.Unmarshal(raw, &parsed) == nil && parsed.Host.Name != "" {
				candidates[idx].HasFlipPulse = true
				candidates[idx].HostName = parsed.Host.Name
				candidates[idx].LanIP = parsed.Host.LanIP
				candidates[idx].RamPct = parsed.Memory.UsedPercent
				candidates[idx].CpuPct = parsed.CPU.UsagePercent
				candidates[idx].ActiveAI = parsed.Summary.AgentsActive
			}
		}(i)
	}
	wg.Wait()

	writeJSON(w, http.StatusOK, map[string]any{
		"state": stName,
		"peers": candidates,
	})
}

func (b *bridgeState) handleRelogin(w http.ResponseWriter, r *http.Request) {
	b.mu.RLock()
	lc := b.localClient
	b.mu.RUnlock()
	if lc == nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]string{"error": "not started"})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 4*time.Second)
	defer cancel()
	if err := lc.StartLoginInteractive(ctx); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (b *bridgeState) handleLogout(w http.ResponseWriter, r *http.Request) {
	b.mu.RLock()
	lc := b.localClient
	b.mu.RUnlock()
	if lc == nil {
		writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 4*time.Second)
	defer cancel()
	_ = lc.Logout(ctx)
	b.mu.Lock()
	b.state = "NeedsLogin"
	b.selfIP = ""
	b.loginURL = ""
	b.mu.Unlock()
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func jstringToGo(env *C.JNIEnv, js C.jstring) string {
	if js == 0 {
		return ""
	}
	cstr := C.jni_get_utf(env, js)
	if cstr == nil {
		return ""
	}
	defer C.jni_release_utf(env, js, cstr)
	return C.GoString(cstr)
}

//export Java_com_mepride_flippulse_EmbeddedTailscale_nativeStart
func Java_com_mepride_flippulse_EmbeddedTailscale_nativeStart(
	env *C.JNIEnv,
	clazz C.jclass,
	jStateDir C.jstring,
	jHostname C.jstring,
	jAuthKey C.jstring,
) C.jint {
	_ = clazz
	stateDir := jstringToGo(env, jStateDir)
	hostname := jstringToGo(env, jHostname)
	authKey := jstringToGo(env, jAuthKey)
	return C.jint(bridge.start(stateDir, hostname, authKey))
}

//export Java_com_mepride_flippulse_EmbeddedTailscale_nativeStop
func Java_com_mepride_flippulse_EmbeddedTailscale_nativeStop(
	env *C.JNIEnv,
	clazz C.jclass,
) {
	_ = env
	_ = clazz
	bridge.stop()
}

// Ensure unsafe is linked for cgo pointer helpers if needed
var _ = unsafe.Pointer(nil)

func main() {}
