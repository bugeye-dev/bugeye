package bridge

import (
	"context"
	"errors"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"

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
	dest := filepath.Join(t.TempDir(), "s.bugeye")
	n, err := New(f.URL, "tok", "t").Download(context.Background(), "/v1/session", dest)
	if err != nil || n == 0 {
		t.Fatalf("%d %v", n, err)
	}
	fi, _ := os.Stat(dest)
	if fi.Mode().Perm() != 0o600 {
		t.Fatalf("mode %v", fi.Mode().Perm())
	}
	_, err = New(f.URL, "bad", "t").Download(context.Background(), "/v1/session", dest+"2")
	if err == nil {
		t.Fatal("expected auth error")
	}
	if _, serr := os.Stat(dest + "2"); serr == nil {
		t.Fatal("failed download left a file")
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
