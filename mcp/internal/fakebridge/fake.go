// Package fakebridge is an in-process bridge built from spec/bridge.md, for tests.
package fakebridge

import (
	"crypto/hmac"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"sync"
)

// Request is one call the fake saw. The token is not kept.
type Request struct {
	Method, Path, Query, Client string
	Body                        string
	Authed                      bool // carried a bearer header
}

// Server behaves like a bridge. Set Approved, Raw and the data before use.
type Server struct {
	*httptest.Server
	Token string

	mu       sync.Mutex
	Approved bool
	NoHello  bool              // behave like a bridge that has no /v1/hello
	BadProof bool              // answer /v1/hello with a wrong proof
	Raw      map[string]string // "GET /v1/path" -> raw reply body, overrides the handler
	Flags    []map[string]any
	Mocks    []map[string]any
	Requests []Request
	nextMock int
}

// New starts a fake with the given token. Close it with Close.
func New(token string) *Server {
	s := &Server{
		Token: token,
		Flags: []map[string]any{{"key": "new_checkout", "enabled": false}},
		Mocks: []map[string]any{{"id": "m1", "enabled": true, "url": "/api/x", "source": "user"}},
		Raw:   map[string]string{},
	}
	s.Server = httptest.NewServer(http.HandlerFunc(s.serve))
	return s
}

// Seen returns a copy of the recorded requests.
func (s *Server) Seen() []Request {
	s.mu.Lock()
	defer s.mu.Unlock()
	return append([]Request(nil), s.Requests...)
}

func fail(w http.ResponseWriter, status int, code, msg string) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(map[string]any{"error": map[string]string{"code": code, "message": msg}})
}

func reply(w http.ResponseWriter, v any) {
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(v)
}

func (s *Server) serve(w http.ResponseWriter, r *http.Request) {
	body, _ := io.ReadAll(io.LimitReader(r.Body, 1<<20))
	s.mu.Lock()
	s.Requests = append(s.Requests, Request{r.Method, r.URL.Path, r.URL.RawQuery, r.Header.Get("X-Bugeye-Client"), string(body), r.Header.Get("Authorization") != ""})
	approved := s.Approved
	noHello, badProof := s.NoHello, s.BadProof
	raw, hasRaw := s.Raw[r.Method+" "+r.URL.Path]
	s.mu.Unlock()

	if r.Header.Get("Origin") != "" {
		fail(w, 403, "forbidden_origin", "browser access is refused")
		return
	}
	if r.Method == "GET" && r.URL.Path == "/v1/hello" {
		nonce := r.URL.Query().Get("nonce")
		if noHello || len(nonce) < 32 {
			fail(w, 404, "not_found", "unknown endpoint")
			return
		}
		m := hmac.New(sha256.New, []byte(s.Token))
		if badProof {
			m = hmac.New(sha256.New, []byte("other"))
		}
		m.Write([]byte(nonce))
		reply(w, map[string]any{"bridge": 1, "proof": hex.EncodeToString(m.Sum(nil))})
		return
	}
	got := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
	if subtle.ConstantTimeCompare([]byte(got), []byte(s.Token)) != 1 {
		fail(w, 401, "unauthorized", "bad token")
		return
	}
	if hasRaw {
		w.Header().Set("Content-Type", "application/json")
		io.WriteString(w, raw)
		return
	}
	isWrite := r.Method == "PUT" || r.Method == "POST" || r.Method == "PATCH" || r.Method == "DELETE"
	if isWrite && !approved {
		fail(w, 403, "approval_required", "the user has not approved writes on the device")
		return
	}

	p := r.URL.Path
	switch {
	case r.Method == "GET" && p == "/v1/info":
		reply(w, map[string]any{"bridge": 1, "platform": "android", "appId": "com.example.app",
			"appVersion": "1.2.3", "bugeyeVersion": "0.1.0", "device": "Pixel 8", "writesApproved": approved})
	case r.Method == "GET" && p == "/v1/network":
		if v := r.URL.Query().Get("since"); v != "" {
			if _, err := strconv.ParseInt(v, 10, 64); err != nil {
				fail(w, 400, "bad_request", "since must be epoch milliseconds")
				return
			}
		}
		reply(w, map[string]any{"untrusted": true, "items": []map[string]any{
			{"id": "c2", "method": "POST", "url": "https://api.example.com/login", "status": 500, "durationMs": 120, "mocked": false, "timestamp": "2026-12-12T10:00:01Z"},
			{"id": "c1", "method": "GET", "url": "https://api.example.com/me", "status": 200, "durationMs": 40, "mocked": false, "timestamp": "2026-12-12T10:00:00Z"},
		}})
	case r.Method == "GET" && strings.HasPrefix(p, "/v1/network/"):
		id := strings.TrimPrefix(p, "/v1/network/")
		if id != "c1" && id != "c2" {
			fail(w, 404, "not_found", "no such call")
			return
		}
		reply(w, map[string]any{"untrusted": true, "id": id, "method": "GET", "url": "https://api.example.com/me",
			"status": 200, "responseBody": map[string]any{"text": "{\"name\":\"a\"}", "truncated": false}})
	case r.Method == "GET" && p == "/v1/events":
		reply(w, map[string]any{"untrusted": true, "items": []map[string]any{{"name": "tap", "value": "buy"}}})
	case r.Method == "GET" && p == "/v1/crashes":
		reply(w, map[string]any{"untrusted": true, "items": []map[string]any{{"id": "x1", "message": "NPE"}}})
	case r.Method == "GET" && p == "/v1/flags":
		reply(w, map[string]any{"untrusted": true, "items": s.Flags})
	case r.Method == "PUT" && strings.HasPrefix(p, "/v1/flags/"):
		key := strings.TrimPrefix(p, "/v1/flags/")
		var in struct {
			Enabled *bool `json:"enabled"`
		}
		if json.Unmarshal(body, &in) != nil || in.Enabled == nil {
			fail(w, 400, "bad_request", "body must be {\"enabled\":bool}")
			return
		}
		for _, f := range s.Flags {
			if f["key"] == key {
				f["enabled"] = *in.Enabled
				reply(w, f)
				return
			}
		}
		fail(w, 404, "not_found", "no such flag")
	case r.Method == "GET" && p == "/v1/mocks":
		reply(w, map[string]any{"untrusted": true, "items": s.Mocks})
	case r.Method == "POST" && p == "/v1/mocks":
		var rule map[string]any
		if json.Unmarshal(body, &rule) != nil || rule == nil {
			fail(w, 400, "bad_request", "body must be a mock rule")
			return
		}
		s.mu.Lock()
		s.nextMock++
		rule["id"] = "b" + strconv.Itoa(s.nextMock)
		rule["source"] = "bridge"
		s.Mocks = append(s.Mocks, rule)
		s.mu.Unlock()
		reply(w, rule)
	case r.Method == "PATCH" && strings.HasPrefix(p, "/v1/mocks/"):
		id := strings.TrimPrefix(p, "/v1/mocks/")
		var in struct {
			Enabled *bool `json:"enabled"`
		}
		if json.Unmarshal(body, &in) != nil || in.Enabled == nil {
			fail(w, 400, "bad_request", "body must be {\"enabled\":bool}")
			return
		}
		for _, m := range s.Mocks {
			if m["id"] == id {
				m["enabled"] = *in.Enabled
				reply(w, m)
				return
			}
		}
		fail(w, 404, "not_found", "no such rule")
	case r.Method == "DELETE" && strings.HasPrefix(p, "/v1/mocks/"):
		id := strings.TrimPrefix(p, "/v1/mocks/")
		s.mu.Lock()
		defer s.mu.Unlock()
		for i, m := range s.Mocks {
			if m["id"] == id {
				s.Mocks = append(s.Mocks[:i], s.Mocks[i+1:]...)
				reply(w, map[string]any{"ok": true})
				return
			}
		}
		fail(w, 404, "not_found", "no such rule")
	case r.Method == "GET" && p == "/v1/session":
		w.Header().Set("Content-Type", "application/zip")
		io.WriteString(w, "PK\x03\x04fake-bundle")
	case r.Method == "GET" && p == "/v1/audit":
		reply(w, map[string]any{"untrusted": true, "items": []map[string]any{}})
	default:
		fail(w, 404, "not_found", "unknown endpoint")
	}
}
