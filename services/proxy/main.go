package main

import (
	"bytes"
	"context"
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/subtle"
	"encoding/base64"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"
)

type state struct {
	Jellyfin      string `json:"jellyfin"`
	Seerr         string `json:"seerr"`
	JellyfinToken string `json:"jellyfinToken"`
	SeerrCookie   string `json:"seerrCookie"`
	UserID        string `json:"userId"`
	UserName      string `json:"userName"`
	SeerrUserID   int    `json:"seerrUserId"`
	ConnectToken  string `json:"connectToken"`
	APIToken      string `json:"apiToken"`
}

func randomToken() string {
	b := make([]byte, 32)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return base64.RawURLEncoding.EncodeToString(b)
}
func base(raw string) (*url.URL, error) {
	u, err := url.Parse(raw)
	if err != nil || u == nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" || u.User != nil || u.RawQuery != "" || u.Fragment != "" {
		return nil, errors.New("use an HTTP(S) service URL without credentials, query or fragment")
	}
	u.Path = strings.TrimRight(u.Path, "/")
	return u, nil
}
func client() *http.Client {
	return &http.Client{Timeout: 15 * time.Second, CheckRedirect: func(_ *http.Request, _ []*http.Request) error { return http.ErrUseLastResponse }}
}
func requestJSON(ctx context.Context, c *http.Client, method, address string, body any, headers http.Header, result any) (http.Header, error) {
	var reader io.Reader
	if body != nil {
		b, e := json.Marshal(body)
		if e != nil {
			return nil, e
		}
		reader = bytes.NewReader(b)
	}
	req, err := http.NewRequestWithContext(ctx, method, address, reader)
	if err != nil {
		return nil, err
	}
	req.Header = headers.Clone()
	if req.Header == nil {
		req.Header = make(http.Header)
	}
	req.Header.Set("Content-Type", "application/json")
	resp, err := c.Do(req)
	if err != nil {
		return nil, errors.New("service connection failed")
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, fmt.Errorf("service returned HTTP %d", resp.StatusCode)
	}
	if result != nil {
		err = json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(result)
	}
	return resp.Header, err
}

// Password is used only to establish the linked viewer's own service sessions.
func link(ctx context.Context, jellyfin, seerr, username, password string) (state, error) {
	if _, err := base(jellyfin); err != nil {
		return state{}, err
	}
	if _, err := base(seerr); err != nil {
		return state{}, err
	}
	s := state{Jellyfin: strings.TrimRight(jellyfin, "/"), Seerr: strings.TrimRight(seerr, "/")}
	c := client()
	var jf struct {
		AccessToken string
		User        struct {
			ID   string
			Name string
		}
	}
	headers := http.Header{"Authorization": {`MediaBrowser Client="Starfish", Device="Starfish proxy", DeviceId="starfish-proxy", Version="0.1.0"`}}
	_, err := requestJSON(ctx, c, "POST", s.Jellyfin+"/Users/AuthenticateByName", map[string]string{"Username": username, "Pw": password}, headers, &jf)
	if err != nil {
		return s, fmt.Errorf("Jellyfin sign-in: %w", err)
	}
	if jf.AccessToken == "" || jf.User.ID == "" {
		return s, errors.New("Jellyfin returned an incomplete viewer identity")
	}
	s.JellyfinToken = jf.AccessToken
	s.UserID = jf.User.ID
	s.UserName = jf.User.Name
	var user struct {
		ID             int    `json:"id"`
		JellyfinUserID string `json:"jellyfinUserId"`
	}
	h, err := requestJSON(ctx, c, "POST", s.Seerr+"/api/v1/auth/jellyfin", map[string]string{"username": username, "password": password}, nil, &user)
	if err != nil {
		revoke(s)
		return s, fmt.Errorf("Seerr sign-in: %w", err)
	}
	for _, cookie := range (&http.Response{Header: h}).Cookies() {
		if cookie.Name == "connect.sid" && cookie.Value != "" {
			s.SeerrCookie = "connect.sid=" + cookie.Value
		}
	}
	s.SeerrUserID = user.ID
	if user.ID <= 0 || user.JellyfinUserID != s.UserID || s.SeerrCookie == "" {
		revoke(s)
		return s, errors.New("Seerr identity does not match the linked Jellyfin viewer")
	}
	// Verify that the issued cookie actually represents the same viewer.
	var me struct {
		ID             int    `json:"id"`
		JellyfinUserID string `json:"jellyfinUserId"`
	}
	_, err = requestJSON(ctx, c, "GET", s.Seerr+"/api/v1/auth/me", nil, http.Header{"Cookie": {s.SeerrCookie}}, &me)
	if err != nil || me.ID != s.SeerrUserID || me.JellyfinUserID != s.UserID {
		revoke(s)
		return s, errors.New("Seerr viewer session could not be verified")
	}
	s.ConnectToken = randomToken()
	s.APIToken = randomToken()
	return s, nil
}
func revoke(s state) {
	c := client()
	for _, item := range []struct {
		url     string
		headers http.Header
	}{{s.Jellyfin + "/Sessions/Logout", http.Header{"X-Emby-Token": {s.JellyfinToken}}}, {s.Seerr + "/api/v1/auth/logout", http.Header{"Cookie": {s.SeerrCookie}}}} {
		if item.headers.Get("X-Emby-Token") == "" && item.headers.Get("Cookie") == "" {
			continue
		}
		_, _ = requestJSON(context.Background(), c, "POST", item.url, nil, item.headers, nil)
	}
}

// Only encrypted service tokens/cookies are persisted. The key stays in a separate private file.
func save(directory string, s state) error {
	if err := os.MkdirAll(directory, 0700); err != nil {
		return err
	}
	if err := os.Chmod(directory, 0700); err != nil {
		return err
	}
	key := make([]byte, 32)
	if _, err := rand.Read(key); err != nil {
		return err
	}
	keyPath := filepath.Join(directory, "state.key")
	f, err := os.OpenFile(keyPath, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
	if err != nil {
		return errors.New("state already exists or cannot be created; refusing to replace it")
	}
	if _, err = f.Write(key); err != nil {
		f.Close()
		return err
	}
	if err = f.Sync(); err != nil {
		f.Close()
		return err
	}
	if err = f.Close(); err != nil {
		return err
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return err
	}
	nonce := make([]byte, gcm.NonceSize())
	if _, err = rand.Read(nonce); err != nil {
		return err
	}
	raw, err := json.Marshal(s)
	if err != nil {
		return err
	}
	// Keep the legacy envelope AAD so a source rename cannot invalidate saved proxy state.
	sealed := gcm.Seal(nonce, nonce, raw, []byte("finesse-proxy-v1"))
	encrypted, err := os.OpenFile(filepath.Join(directory, "state.enc"), os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
	if err != nil {
		return err
	}
	defer encrypted.Close()
	if _, err = encrypted.Write(sealed); err != nil {
		return err
	}
	return encrypted.Sync()
}
func load(directory string) (state, error) {
	var s state
	key, err := os.ReadFile(filepath.Join(directory, "state.key"))
	if err != nil {
		return s, err
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return s, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return s, err
	}
	sealed, err := os.ReadFile(filepath.Join(directory, "state.enc"))
	if err != nil {
		return s, err
	}
	if len(sealed) < gcm.NonceSize() {
		return s, errors.New("invalid encrypted state")
	}
	raw, err := gcm.Open(nil, sealed[:gcm.NonceSize()], sealed[gcm.NonceSize():], []byte("finesse-proxy-v1"))
	if err != nil {
		return s, errors.New("encrypted state authentication failed")
	}
	err = json.Unmarshal(raw, &s)
	if err == nil && (len(s.ConnectToken) < 32 || len(s.APIToken) < 32 || s.JellyfinToken == "" || s.SeerrCookie == "" || s.UserID == "" || s.SeerrUserID <= 0) {
		err = errors.New("incomplete linked viewer state")
	}
	return s, err
}

func equal(a, b string) bool { return subtle.ConstantTimeCompare([]byte(a), []byte(b)) == 1 }
func unsafePath(path string) bool {
	for _, part := range strings.Split(path, "/") {
		for n := 0; n < 5; n++ {
			decoded, err := url.PathUnescape(part)
			if err != nil || decoded == "." || decoded == ".." || strings.ContainsAny(decoded, "/\\\x00") {
				return true
			}
			if decoded == part {
				break
			}
			part = decoded
			if n == 4 {
				return true
			}
		}
	}
	return false
}
func cleanCredentials(q url.Values) {
	for name := range q {
		normalized := strings.NewReplacer("_", "", "-", "").Replace(strings.ToLower(name))
		switch normalized {
		case "apikey", "token", "accesstoken", "authorization", "xembytoken":
			q.Del(name)
		}
	}
}
func jsonResponse(w http.ResponseWriter, value any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	_ = json.NewEncoder(w).Encode(value)
}
func gateway(s state) (http.Handler, error) {
	jf, err := base(s.Jellyfin)
	if err != nil {
		return nil, err
	}
	se, err := base(s.Seerr)
	if err != nil {
		return nil, err
	}
	transport := http.DefaultTransport.(*http.Transport).Clone()
	transport.Proxy = nil
	transport.ResponseHeaderTimeout = 15 * time.Second
	transport.MaxIdleConnsPerHost = 16
	proxy := func(target *url.URL, prefix string, isJellyfin bool) *httputil.ReverseProxy {
		return &httputil.ReverseProxy{
			Transport: transport,
			Rewrite: func(p *httputil.ProxyRequest) {
				path := strings.TrimPrefix(p.In.URL.Path, prefix)
				escaped := strings.TrimPrefix(p.In.URL.EscapedPath(), prefix)
				p.SetURL(target)
				p.Out.URL.Path = target.Path + path
				p.Out.URL.RawPath = target.EscapedPath() + escaped
				q := p.Out.URL.Query()
				cleanCredentials(q)
				p.Out.URL.RawQuery = q.Encode()
				for _, name := range []string{"Authorization", "Proxy-Authorization", "Cookie", "X-Emby-Token", "X-MediaBrowser-Token", "X-Api-Key", "X-Forwarded-For", "X-Forwarded-Host", "X-Forwarded-Proto", "Forwarded", "Origin", "Referer", "Idempotency-Key", "X-Idempotency-Key"} {
					p.Out.Header.Del(name)
				}
				if isJellyfin {
					p.Out.Header.Set("X-Emby-Token", s.JellyfinToken)
				} else {
					p.Out.Header.Set("Cookie", s.SeerrCookie)
				}
				// Never advertise the private connection URL or caller-selected upstreams.
				p.Out.Host = target.Host
			},
			ModifyResponse: func(resp *http.Response) error {
				resp.Header.Del("Set-Cookie")
				if resp.StatusCode >= 300 && resp.StatusCode < 400 {
					resp.Body.Close()
					return errors.New("upstream redirect refused")
				}
				return nil
			},
			ErrorHandler: func(w http.ResponseWriter, r *http.Request, err error) {
				http.Error(w, "The media service could not complete this request.", http.StatusBadGateway)
			},
		}
	}
	jp, sp := proxy(jf, "/jellyfin", true), proxy(se, "/seerr", false)
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Referrer-Policy", "no-referrer")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		if r.URL.Path == "/health" && r.Method == "GET" {
			jsonResponse(w, map[string]any{"service": "starfish-proxy", "version": 1})
			return
		}
		if unsafePath(r.URL.EscapedPath()) {
			http.Error(w, "Invalid path.", 400)
			return
		}
		if strings.HasPrefix(r.URL.Path, "/connect/") {
			if r.Method != "GET" || !equal(strings.TrimPrefix(r.URL.Path, "/connect/"), s.ConnectToken) {
				http.NotFound(w, r)
				return
			}
			jsonResponse(w, map[string]any{"protocol": 1, "userId": s.UserID, "userName": s.UserName, "token": s.APIToken, "jellyfinPath": "/jellyfin", "seerrPath": "/seerr", "seerrUserId": s.SeerrUserID, "seerrCookie": "connect.sid=" + s.APIToken})
			return
		}
		token := r.Header.Get("X-Emby-Token")
		if strings.HasPrefix(r.Header.Get("Authorization"), "Bearer ") {
			token = strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
		}
		if c, err := r.Cookie("connect.sid"); token == "" && err == nil && strings.HasPrefix(r.URL.Path, "/seerr/") {
			token = c.Value
		}
		if !equal(token, s.APIToken) {
			http.Error(w, "A Starfish connection is required.", 401)
			return
		}
		// Limit uploads/API bodies; streamed responses (including video) are never buffered here.
		r.Body = http.MaxBytesReader(w, r.Body, 1<<20)
		lowerPath := strings.ToLower(strings.TrimRight(r.URL.Path, "/"))
		switch {
		case strings.HasPrefix(r.URL.Path, "/jellyfin/"):
			if strings.HasPrefix(lowerPath, "/jellyfin/users/authenticate") || lowerPath == "/jellyfin/sessions/logout" {
				http.Error(w, "This connection uses its linked viewer.", 403)
				return
			}
			jp.ServeHTTP(w, r)
		case strings.HasPrefix(r.URL.Path, "/seerr/api/v1/"):
			if strings.HasPrefix(lowerPath, "/seerr/api/v1/auth/") && lowerPath != "/seerr/api/v1/auth/me" {
				http.Error(w, "This connection uses its linked viewer.", 403)
				return
			}
			sp.ServeHTTP(w, r)
		default:
			http.NotFound(w, r)
		}
	}), nil
}

func main() {
	if err := execute(os.Args[1:]); err != nil {
		log.Fatal(err)
	}
}
func execute(args []string) error {
	if len(args) == 0 {
		return errors.New("usage: starfish-proxy setup|serve [flags]")
	}
	flags := flag.NewFlagSet(args[0], flag.ContinueOnError)
	directory := flags.String("data", "", "private state directory (required)")
	listen := flags.String("listen", "127.0.0.1:4180", "listen address")
	jellyfin := flags.String("jellyfin", "", "existing Jellyfin URL")
	seerr := flags.String("seerr", "", "existing Seerr URL")
	public := flags.String("public-url", "", "client-reachable proxy URL")
	if err := flags.Parse(args[1:]); err != nil {
		return err
	}
	if *directory == "" {
		return errors.New("provide -data")
	}
	switch args[0] {
	case "setup":
		u, err := base(*public)
		if err != nil {
			return err
		}
		if u.Path != "" {
			return errors.New("public URL must be an origin without a path")
		}
		if _, err := os.Stat(filepath.Join(*directory, "state.key")); err == nil {
			return errors.New("proxy is already configured; refusing to replace its viewer")
		}
		var credentials struct {
			Username string `json:"username"`
			Password string `json:"password"`
		}
		decoder := json.NewDecoder(io.LimitReader(os.Stdin, 16384))
		decoder.DisallowUnknownFields()
		if err := decoder.Decode(&credentials); err != nil {
			return errors.New("provide username/password JSON on standard input")
		}
		if strings.TrimSpace(credentials.Username) == "" || credentials.Password == "" {
			return errors.New("provide a nonempty viewer username and password")
		}
		s, err := link(context.Background(), *jellyfin, *seerr, credentials.Username, credentials.Password)
		credentials.Password = ""
		if err != nil {
			return err
		}
		if err = save(*directory, s); err != nil {
			revoke(s)
			return err
		}
		fmt.Println(strings.TrimRight(u.String(), "/") + "/connect/" + s.ConnectToken)
		return nil
	case "serve":
		s, err := load(*directory)
		if err != nil {
			return err
		}
		handler, err := gateway(s)
		if err != nil {
			return err
		}
		server := &http.Server{Addr: *listen, Handler: handler, ReadHeaderTimeout: 5 * time.Second, IdleTimeout: 60 * time.Second, MaxHeaderBytes: 16384}
		listener, err := net.Listen("tcp", *listen)
		if err != nil {
			return err
		}
		ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
		defer stop()
		go func() {
			<-ctx.Done()
			deadline, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()
			_ = server.Shutdown(deadline)
		}()
		log.Printf("Starfish proxy listening on %s (Jellyfin and Seerr)", listener.Addr())
		err = server.Serve(listener)
		if errors.Is(err, http.ErrServerClosed) {
			return nil
		}
		return err
	default:
		return errors.New("choose setup or serve")
	}
}
