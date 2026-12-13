package bridge

import (
	"context"
	"errors"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"unicode/utf8"

	"github.com/bugeye-dev/bugeye/mcp/internal/fakebridge"
)

func TestInfoAndClientHeader(t *testing.T) {
	f := fakebridge.New("tok")
	defer f.Close()
	c := New(f.URL, "tok", strings.Repeat("n", 60))
	b, err := c.JSON(context.Background(), "GET", "/v1/info", nil, nil)
	if err != nil || !strings.Contains(string(b), `"bridge":1`) {
		t.Fatalf("%s %v", b, err)
	}
	if got := f.Seen()[0].Client; len(got) != 40 {
		t.Fatalf("client header length %d, want 40", len(got))
	}
}

func TestQueryIsSent(t *testing.T) {
	f := fakebridge.New("tok")
	defer f.Close()
	c := New(f.URL, "tok", "t")
	q := url.Values{"status": {"failed"}, "limit": {"5"}}
	if _, err := c.JSON(context.Background(), "GET", "/v1/network", q, nil); err != nil {
		t.Fatal(err)
	}
	if got := f.Seen()[0].Query; got != "limit=5&status=failed" {
		t.Fatal(got)
	}
}

func TestErrors(t *testing.T) {
	f := fakebridge.New("tok")
	defer f.Close()
	ctx := context.Background()

	_, err := New(f.URL, "wrong", "t").JSON(ctx, "GET", "/v1/info", nil, nil)
	var be *Error
	if !errors.As(err, &be) || be.Code != "unauthorized" || be.Status != 401 {
		t.Fatalf("unauthorized: %v", err)
	}

	_, err = New(f.URL, "tok", "t").JSON(ctx, "PUT", "/v1/flags/new_checkout", nil, map[string]bool{"enabled": true})
	if !errors.As(err, &be) || be.Code != "approval_required" {
		t.Fatalf("approval: %v", err)
	}

	f.Raw["GET /v1/flags"] = `{"flags": [`
	_, err = New(f.URL, "tok", "t").JSON(ctx, "GET", "/v1/flags", nil, nil)
	if !errors.Is(err, ErrMalformed) {
		t.Fatalf("malformed: %v", err)
	}

	f.Raw["GET /v1/events"] = `{"x":"` + strings.Repeat("a", maxJSON) + `"}`
	_, err = New(f.URL, "tok", "t").JSON(ctx, "GET", "/v1/events", nil, nil)
	if !errors.Is(err, ErrTooLarge) {
		t.Fatalf("too large: %v", err)
	}
}

func TestUnreachable(t *testing.T) {
	f := fakebridge.New("tok")
	base := f.URL
	f.Close()
	_, err := New(base, "tok", "t").JSON(context.Background(), "GET", "/v1/info", nil, nil)
	if !errors.Is(err, ErrUnreachable) {
		t.Fatalf("%v", err)
	}
}

func TestErrorWithoutEnvelope(t *testing.T) {
	f := fakebridge.New("tok")
	defer f.Close()
	// An unknown path replies 404 in the spec envelope; a non-JSON error must not leak its body.
	c := New(f.URL, "tok", "t")
	_, err := c.JSON(context.Background(), "GET", "/nope", nil, nil)
	var be *Error
	if !errors.As(err, &be) || be.Code != "not_found" {
		t.Fatalf("%v", err)
	}
}

func TestDownload(t *testing.T) {
	f := fakebridge.New("tok")
	defer f.Close()
	dir := filepath.Join(t.TempDir(), "cache", "bugeye-mcp")
	keep := filepath.Join(t.TempDir(), "keep.txt")
	os.WriteFile(keep, []byte("mine"), 0o600)

	p1, n, err := New(f.URL, "tok", "t").Download(context.Background(), "/v1/session", dir)
	if err != nil || n == 0 || filepath.Dir(p1) != dir {
		t.Fatalf("%q %d %v", p1, n, err)
	}
	p2, _, err := New(f.URL, "tok", "t").Download(context.Background(), "/v1/session", dir)
	if err != nil || p1 == p2 {
		t.Fatalf("second download reused %q: %v", p1, err)
	}
	fi, _ := os.Stat(p1)
	if fi.Mode().Perm() != 0o600 {
		t.Fatalf("mode %v", fi.Mode().Perm())
	}
	if b, _ := os.ReadFile(keep); string(b) != "mine" {
		t.Fatal("unrelated file changed")
	}

	before, _ := os.ReadDir(dir)
	if _, _, err = New(f.URL, "bad", "t").Download(context.Background(), "/v1/session", dir); err == nil {
		t.Fatal("expected auth error")
	}
	if after, _ := os.ReadDir(dir); len(after) != len(before) {
		t.Fatal("failed download left a file or removed one")
	}
}

func TestVerify(t *testing.T) {
	f := fakebridge.New("tok")
	defer f.Close()
	ctx := context.Background()
	if err := New(f.URL, "tok", "t").Verify(ctx); err != nil {
		t.Fatal(err)
	}
	if err := New(f.URL, "other-token", "t").Verify(ctx); !errors.Is(err, ErrUnproven) {
		t.Fatalf("wrong token: %v", err)
	}
	f.BadProof = true
	if err := New(f.URL, "tok", "t").Verify(ctx); !errors.Is(err, ErrUnproven) {
		t.Fatalf("bad proof: %v", err)
	}
	f.BadProof, f.NoHello = false, true
	if err := New(f.URL, "tok", "t").Verify(ctx); !errors.Is(err, ErrUnproven) {
		t.Fatalf("no hello: %v", err)
	}
	for _, r := range f.Seen() {
		if r.Authed {
			t.Fatal("Verify sent the token")
		}
	}
	f.Close()
	if err := New(f.URL, "tok", "t").Verify(ctx); !errors.Is(err, ErrUnreachable) {
		t.Fatalf("closed: %v", err)
	}
}

func TestIgnoresProxyEnvironment(t *testing.T) {
	c := New("http://192.0.2.1:47831", "tok", "t") // a LAN address, not exempt from proxies
	tr, ok := c.HTTP.Transport.(*http.Transport)
	if !ok || tr.Proxy != nil {
		t.Fatal("client would use a proxy")
	}
}

func TestClientNameIsCleaned(t *testing.T) {
	got := New("http://x", "t", "Cl\u202eau\u200bde\n"+strings.Repeat("é", 60)).Name
	if strings.ContainsAny(got, "\u202e\u200b\n") || len([]rune(got)) != 40 || !utf8.ValidString(got) {
		t.Fatalf("%q", got)
	}
}
