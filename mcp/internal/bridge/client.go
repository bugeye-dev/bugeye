// Package bridge is a small client for the Bugeye AI bridge (spec/bridge.md).
// It never logs tokens or response bodies.
package bridge

import (
	"bytes"
	"context"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"
	"unicode"
)

// maxJSON caps what we read for a JSON reply. The bridge caps bodies at 256 KiB
// each, so anything bigger is not a bridge.
const maxJSON = 8 << 20

// maxSession caps the .bugeye bundle download.
const maxSession = 256 << 20

// Error is a bridge error reply: {"error":{"code","message"}}.
type Error struct {
	Status  int
	Code    string
	Message string
}

func (e *Error) Error() string {
	return fmt.Sprintf("bridge error %d %s: %s", e.Status, e.Code, e.Message)
}

// ErrUnreachable means no HTTP reply came back at all.
var ErrUnreachable = errors.New("bridge unreachable")

// ErrMalformed means the reply was not the JSON the spec promises.
var ErrMalformed = errors.New("bridge sent malformed JSON")

// ErrTooLarge means the reply went over the read cap.
var ErrTooLarge = errors.New("bridge reply too large")

// ErrUnproven means the peer did not prove it holds our token, so the token was not sent.
var ErrUnproven = errors.New("bridge did not prove it holds the token")

// Client talks to one bridge.
type Client struct {
	Base  string // e.g. http://127.0.0.1:47831
	Token string
	Name  string // sent as X-Bugeye-Client, shown in the on-device prompt
	HTTP  *http.Client
}

// NewHTTPClient returns a client that ignores HTTP(S)_PROXY: the token and the
// captured data must go straight to the device, never through a proxy.
func NewHTTPClient(timeout time.Duration) *http.Client {
	t := http.DefaultTransport.(*http.Transport).Clone()
	t.Proxy = nil
	return &http.Client{Timeout: timeout, Transport: t}
}

// New makes a client with a short default timeout.
func New(base, token, name string) *Client {
	name = cleanName(name)
	return &Client{
		Base:  strings.TrimRight(base, "/"),
		Token: token,
		Name:  name,
		HTTP:  NewHTTPClient(30 * time.Second),
	}
}

func (c *Client) request(ctx context.Context, method, path string, q url.Values, body any) (*http.Response, error) {
	u := c.Base + path
	if len(q) > 0 {
		u += "?" + q.Encode()
	}
	var rd io.Reader
	if body != nil {
		b, err := json.Marshal(body)
		if err != nil {
			return nil, err
		}
		rd = bytes.NewReader(b)
	}
	req, err := http.NewRequestWithContext(ctx, method, u, rd)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Authorization", "Bearer "+c.Token)
	if c.Name != "" {
		req.Header.Set("X-Bugeye-Client", c.Name)
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := c.HTTP.Do(req)
	if err != nil {
		// The URL error text could carry the host only, but keep it generic anyway.
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		return nil, ErrUnreachable
	}
	return resp, nil
}

func readError(resp *http.Response) error {
	b, _ := io.ReadAll(io.LimitReader(resp.Body, 64<<10))
	var env struct {
		Error struct {
			Code    string `json:"code"`
			Message string `json:"message"`
		} `json:"error"`
	}
	e := &Error{Status: resp.StatusCode}
	if json.Unmarshal(b, &env) == nil && env.Error.Code != "" {
		e.Code = env.Error.Code
		e.Message = env.Error.Message
		if len(e.Message) > 200 {
			e.Message = e.Message[:200]
		}
	} else {
		e.Code = "unknown"
		e.Message = "unexpected reply"
	}
	return e
}

// JSON sends a request and returns the reply, checked to be valid JSON.
func (c *Client) JSON(ctx context.Context, method, path string, q url.Values, body any) (json.RawMessage, error) {
	resp, err := c.request(ctx, method, path, q, body)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 300 {
		return nil, readError(resp)
	}
	b, err := io.ReadAll(io.LimitReader(resp.Body, maxJSON+1))
	if err != nil {
		return nil, ErrUnreachable
	}
	if len(b) > maxJSON {
		return nil, ErrTooLarge
	}
	if len(bytes.TrimSpace(b)) == 0 && resp.StatusCode == http.StatusNoContent {
		return json.RawMessage(`{"ok":true}`), nil
	}
	if !json.Valid(b) {
		return nil, ErrMalformed
	}
	return b, nil
}

// Download saves GET path as a new file in dir and returns its path and size.
// The name is generated, the file is created exclusively (mode 0600), and only
// that file is removed if the copy fails.
func (c *Client) Download(ctx context.Context, path, dir string) (string, int64, error) {
	resp, err := c.request(ctx, http.MethodGet, path, nil, nil)
	if err != nil {
		return "", 0, err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 300 {
		return "", 0, readError(resp)
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return "", 0, fmt.Errorf("creating %s: %w", dir, err)
	}
	var f *os.File
	var dest string
	for i := 0; i < 5 && f == nil; i++ {
		r := make([]byte, 8)
		if _, err := rand.Read(r); err != nil {
			return "", 0, err
		}
		dest = filepath.Join(dir, "session-"+hex.EncodeToString(r)+".bugeye")
		f, err = os.OpenFile(dest, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o600)
		if err != nil && !errors.Is(err, os.ErrExist) {
			return "", 0, fmt.Errorf("saving session: %w", err)
		}
	}
	if f == nil {
		return "", 0, errors.New("saving session: could not pick a free file name")
	}
	n, err := io.Copy(f, io.LimitReader(resp.Body, maxSession+1))
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err == nil && n > maxSession {
		err = ErrTooLarge
	}
	if err != nil {
		os.Remove(dest)
		if errors.Is(err, ErrTooLarge) {
			return "", 0, err
		}
		return "", 0, fmt.Errorf("saving session: %w", err)
	}
	return dest, n, nil
}

// Verify asks the peer to prove it holds the token, without sending the token:
// GET /v1/hello?nonce=N must answer HMAC-SHA256(token, N). Call it before any
// authenticated request to a bridge found by discovery.
func (c *Client) Verify(ctx context.Context) error {
	n := make([]byte, 16)
	if _, err := rand.Read(n); err != nil {
		return err
	}
	nonce := hex.EncodeToString(n)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, c.Base+"/v1/hello?nonce="+nonce, nil)
	if err != nil {
		return err
	}
	resp, err := c.HTTP.Do(req)
	if err != nil {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		return ErrUnreachable
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return ErrUnproven
	}
	var out struct {
		Bridge int    `json:"bridge"`
		Proof  string `json:"proof"`
	}
	if json.NewDecoder(io.LimitReader(resp.Body, 4<<10)).Decode(&out) != nil || out.Bridge != 1 {
		return ErrUnproven
	}
	got, err := hex.DecodeString(out.Proof)
	if err != nil {
		return ErrUnproven
	}
	m := hmac.New(sha256.New, []byte(c.Token))
	m.Write([]byte(nonce))
	if !hmac.Equal(got, m.Sum(nil)) {
		return ErrUnproven
	}
	return nil
}

// cleanName drops control and format characters (bidi overrides, zero-width)
// and cuts to 40 characters, on a character boundary.
func cleanName(s string) string {
	var out []rune
	for _, r := range s {
		if unicode.IsControl(r) || unicode.Is(unicode.Cf, r) {
			continue
		}
		if len(out) == 40 {
			break
		}
		out = append(out, r)
	}
	return string(out)
}
