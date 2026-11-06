package main

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func fixtureState(server string) state {
	return state{Jellyfin: server + "/jf", Seerr: server + "/se", JellyfinToken: "upstream-jf-secret", SeerrCookie: "connect.sid=upstream-se-secret", UserID: "viewer", UserName: "Viewer", SeerrUserID: 7, ConnectToken: strings.Repeat("c", 43), APIToken: strings.Repeat("a", 43)}
}
func fixtureGateway(t *testing.T, upstream http.HandlerFunc) (state, *httptest.Server) {
	t.Helper()
	u := httptest.NewServer(upstream)
	t.Cleanup(u.Close)
	s := fixtureState(u.URL)
	handler, err := gateway(s)
	if err != nil {
		t.Fatal(err)
	}
	p := httptest.NewServer(handler)
	t.Cleanup(p.Close)
	return s, p
}
func get(t *testing.T, address, token string) *http.Response {
	t.Helper()
	req, _ := http.NewRequest("GET", address, nil)
	if token != "" {
		req.Header.Set("X-Emby-Token", token)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { resp.Body.Close() })
	return resp
}

func TestPrivateBootstrapDoesNotExposeServiceCredentials(t *testing.T) {
	s, p := fixtureGateway(t, func(w http.ResponseWriter, r *http.Request) { t.Error("bootstrap reached upstream") })
	for _, path := range []string{"/connect/wrong", "/jellyfin/Items", "/seerr/api/v1/auth/me"} {
		r := get(t, p.URL+path, "")
		if r.StatusCode < 400 {
			t.Fatalf("unauthorized route %s returned %d", path, r.StatusCode)
		}
	}
	r := get(t, p.URL+"/connect/"+s.ConnectToken, "")
	body, _ := io.ReadAll(r.Body)
	if r.StatusCode != 200 || !strings.Contains(string(body), s.APIToken) {
		t.Fatal("missing opaque bootstrap")
	}
	if strings.Contains(string(body), s.JellyfinToken) || strings.Contains(string(body), s.SeerrCookie) {
		t.Fatal("upstream credentials escaped")
	}
	if r.Header.Get("Cache-Control") != "no-store" || r.Header.Get("Referrer-Policy") != "no-referrer" {
		t.Fatal("private bootstrap is cacheable")
	}
}

func TestServiceAuthIsolationPathsAndRange(t *testing.T) {
	seen := make(chan *http.Request, 2)
	s, p := fixtureGateway(t, func(w http.ResponseWriter, r *http.Request) {
		seen <- r.Clone(context.Background())
		w.Header().Set("Set-Cookie", "connect.sid=upstream-secret")
		w.Header().Set("Content-Range", "bytes 0-3/100")
		w.WriteHeader(206)
		_, _ = w.Write([]byte("test"))
	})
	for _, path := range []string{"/jellyfin/Videos/movie/stream?ApiKey=bad&MediaSourceId=source", "/seerr/api/v1/request?token=bad&take=20"} {
		req, _ := http.NewRequest("GET", p.URL+path, nil)
		req.Header.Set("X-Emby-Token", s.APIToken)
		req.Header.Set("Cookie", "connect.sid=caller; foreign=secret")
		req.Header.Set("X-Api-Key", "caller-admin")
		req.Header.Set("Range", "bytes=0-3")
		req.Header.Set("X-Forwarded-Host", "evil.invalid")
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		io.Copy(io.Discard, resp.Body)
		resp.Body.Close()
		if resp.StatusCode != 206 || resp.Header.Get("Content-Range") != "bytes 0-3/100" || resp.Header.Get("Set-Cookie") != "" {
			t.Fatal("range or cookie isolation failed")
		}
		upstream := <-seen
		if upstream.Header.Get("X-Api-Key") != "" || upstream.Header.Get("X-Forwarded-Host") != "" || upstream.Header.Get("Range") != "bytes=0-3" {
			t.Fatal("incorrect forwarded headers")
		}
		if upstream.URL.Query().Get("ApiKey") != "" || upstream.URL.Query().Get("token") != "" {
			t.Fatal("query credentials forwarded")
		}
		if strings.HasPrefix(path, "/jellyfin") {
			if upstream.URL.Path != "/jf/Videos/movie/stream" || upstream.Header.Get("X-Emby-Token") != s.JellyfinToken || upstream.Header.Get("Cookie") != "" {
				t.Fatal("Jellyfin auth/path mismatch")
			}
		} else if upstream.URL.Path != "/se/api/v1/request" || upstream.Header.Get("Cookie") != s.SeerrCookie || upstream.Header.Get("X-Emby-Token") != "" {
			t.Fatal("Seerr auth/path mismatch")
		}
	}
}

func TestSeerrOpaqueCookieNeverLeavesProxy(t *testing.T) {
	s, p := fixtureGateway(t, func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Cookie") != "connect.sid=upstream-se-secret" {
			t.Error("wrong cookie")
		}
		w.Write([]byte(`{"id":7}`))
	})
	req, _ := http.NewRequest("GET", p.URL+"/seerr/api/v1/auth/me", nil)
	req.AddCookie(&http.Cookie{Name: "connect.sid", Value: s.APIToken})
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		t.Fatal(resp.Status)
	}
}

func TestTraversalUnknownServicesAndSharedLogoutAreRejected(t *testing.T) {
	s, p := fixtureGateway(t, func(w http.ResponseWriter, r *http.Request) { t.Error("rejected request reached upstream") })
	for _, path := range []string{"/jellyfin/%2e%2e/seerr/api/v1/request", "/jellyfin/%252e%252e/seerr", "/jellyfin/abc%2f..%2fseerr", "/radarr/api/v3/movie", "/seerr/api/v1/auth/logout", "/jellyfin/Sessions/Logout", "/jellyfin/Users/AuthenticateByName", "/jellyfin/users/authenticatebyname", "/jellyfin/sessions/logout/", "/seerr/api/v1/auth/LOGOUT"} {
		r := get(t, p.URL+path, s.APIToken)
		if r.StatusCode < 400 {
			t.Errorf("accepted %s", path)
		}
	}
}

func TestRedirectDoesNotFollowOrLeakCredentials(t *testing.T) {
	followed := false
	target := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { followed = true }))
	defer target.Close()
	s, p := fixtureGateway(t, func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Location", target.URL)
		w.WriteHeader(302)
	})
	r := get(t, p.URL+"/jellyfin/Items", s.APIToken)
	if r.StatusCode != 502 || followed || r.Header.Get("Location") != "" {
		t.Fatal("unsafe redirect")
	}
}

func TestVideoFlushesBeforeCompletionAndClientCancellationStopsUpstream(t *testing.T) {
	cancelled := make(chan struct{})
	s, p := fixtureGateway(t, func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "video/mp4")
		w.Write([]byte("first"))
		w.(http.Flusher).Flush()
		<-r.Context().Done()
		close(cancelled)
	})
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	req, _ := http.NewRequestWithContext(ctx, "GET", p.URL+"/jellyfin/Videos/movie/stream", nil)
	req.Header.Set("X-Emby-Token", s.APIToken)
	c := &http.Client{Timeout: 3 * time.Second}
	resp, err := c.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	buf := make([]byte, 5)
	if _, err = io.ReadFull(resp.Body, buf); err != nil || string(buf) != "first" {
		t.Fatal("video was buffered")
	}
	cancel()
	resp.Body.Close()
	select {
	case <-cancelled:
	case <-time.After(2 * time.Second):
		t.Fatal("abandoned stream kept upstream alive")
	}
}

func TestEncryptedStateRoundTripTamperAndNoOverwrite(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "state")
	s := fixtureState("http://fixture.invalid")
	if err := save(dir, s); err != nil {
		t.Fatal(err)
	}
	raw, err := os.ReadFile(filepath.Join(dir, "state.enc"))
	if err != nil {
		t.Fatal(err)
	}
	for _, secret := range []string{s.JellyfinToken, s.SeerrCookie, s.APIToken, s.ConnectToken} {
		if strings.Contains(string(raw), secret) {
			t.Fatal("plaintext persisted")
		}
	}
	got, err := load(dir)
	if err != nil || got != s {
		t.Fatal("state roundtrip failed", err)
	}
	if err = save(dir, s); err == nil {
		t.Fatal("overwrote live config")
	}
	for _, file := range []string{"state.key", "state.enc"} {
		info, _ := os.Stat(filepath.Join(dir, file))
		if info.Mode().Perm() != 0600 {
			t.Fatal("unsafe file permissions")
		}
	}
	raw[len(raw)-1] ^= 1
	os.WriteFile(filepath.Join(dir, "state.enc"), raw, 0600)
	if _, err = load(dir); err == nil {
		t.Fatal("tamper accepted")
	}
}

func TestViewerLinkVerifiesIdentityAndRevokesMismatches(t *testing.T) {
	for _, mismatch := range []bool{false, true} {
		t.Run(map[bool]string{true: "mismatch", false: "matching"}[mismatch], func(t *testing.T) {
			jfLogout, seLogout := false, false
			u := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				w.Header().Set("Content-Type", "application/json")
				switch r.URL.Path {
				case "/Users/AuthenticateByName":
					var body map[string]string
					json.NewDecoder(r.Body).Decode(&body)
					if body["Username"] != "viewer" || body["Pw"] != "fixture-password" {
						t.Error("wrong Jellyfin credentials")
					}
					io.WriteString(w, `{"AccessToken":"fixture-jf","User":{"Id":"viewer","Name":"Viewer"}}`)
				case "/api/v1/auth/jellyfin":
					w.Header().Set("Set-Cookie", "connect.sid=fixture-se; HttpOnly; Path=/")
					id := "viewer"
					if mismatch {
						id = "other"
					}
					json.NewEncoder(w).Encode(map[string]any{"id": 7, "jellyfinUserId": id})
				case "/api/v1/auth/me":
					if r.Header.Get("Cookie") != "connect.sid=fixture-se" {
						t.Error("cookie not verified")
					}
					io.WriteString(w, `{"id":7,"jellyfinUserId":"viewer"}`)
				case "/Sessions/Logout":
					jfLogout = true
					w.WriteHeader(204)
				case "/api/v1/auth/logout":
					seLogout = true
					w.WriteHeader(204)
				default:
					t.Error("unexpected route", r.URL.Path)
					w.WriteHeader(404)
				}
			}))
			defer u.Close()
			s, err := link(context.Background(), u.URL, u.URL, "viewer", "fixture-password")
			if mismatch {
				if err == nil || !jfLogout || !seLogout {
					t.Fatal("identity mismatch did not revoke sessions")
				}
			} else if err != nil || s.UserID != "viewer" || len(s.ConnectToken) < 32 {
				t.Fatal("valid viewer rejected", err)
			}
		})
	}
}

func TestDroppedPostAcknowledgementIsNotRetried(t *testing.T) {
	var writes atomic.Int32
	s, p := fixtureGateway(t, func(w http.ResponseWriter, r *http.Request) {
		if r.Method == "GET" {
			w.WriteHeader(204)
			return
		}
		writes.Add(1)
		if r.Header.Get("Idempotency-Key") != "" {
			t.Error("unverified idempotency assertion forwarded")
		}
		conn, _, err := w.(http.Hijacker).Hijack()
		if err != nil {
			t.Error(err)
			return
		}
		conn.Close()
	})
	prime := get(t, p.URL+"/seerr/api/v1/auth/me", s.APIToken)
	prime.Body.Close()
	req, _ := http.NewRequest("POST", p.URL+"/seerr/api/v1/request", nil)
	req.Header.Set("X-Emby-Token", s.APIToken)
	req.Header.Set("Idempotency-Key", "unsupported-fixture-key")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != 502 || writes.Load() != 1 {
		t.Fatalf("uncertain POST replayed or misreported: status=%d writes=%d", resp.StatusCode, writes.Load())
	}
}
