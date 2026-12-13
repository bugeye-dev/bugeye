// Package token finds and stores the bridge token. It is never logged or printed.
package token

import (
	"errors"
	"os"
	"path/filepath"
	"strings"
)

const envVar = "BUGEYE_TOKEN"

// ErrMissing means neither BUGEYE_TOKEN nor a stored token exists.
var ErrMissing = errors.New("no bridge token: set BUGEYE_TOKEN or run `bugeye-mcp token set`")

// Store keeps the token in one file under Dir.
type Store struct{ Dir string }

// DefaultStore uses the user config dir, e.g. ~/.config/bugeye on Linux.
func DefaultStore() (Store, error) {
	d, err := os.UserConfigDir()
	if err != nil {
		return Store{}, err
	}
	return Store{Dir: filepath.Join(d, "bugeye")}, nil
}

func (s Store) path() string { return filepath.Join(s.Dir, "mcp-token") }

// Get returns BUGEYE_TOKEN if set, else the stored token.
func (s Store) Get() (string, error) {
	if v := strings.TrimSpace(os.Getenv(envVar)); v != "" {
		return v, nil
	}
	b, err := os.ReadFile(s.path())
	if errors.Is(err, os.ErrNotExist) {
		return "", ErrMissing
	}
	if err != nil {
		return "", err
	}
	if v := strings.TrimSpace(string(b)); v != "" {
		return v, nil
	}
	return "", ErrMissing
}

// Set writes the token with mode 0600.
func (s Store) Set(tok string) error {
	tok = strings.TrimSpace(tok)
	if tok == "" {
		return errors.New("empty token")
	}
	if err := os.MkdirAll(s.Dir, 0o700); err != nil {
		return err
	}
	// Write to a temp file first so the token is never world-readable.
	tmp, err := os.CreateTemp(s.Dir, ".mcp-token-*")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	if err := tmp.Chmod(0o600); err != nil {
		tmp.Close()
		return err
	}
	if _, err := tmp.WriteString(tok + "\n"); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmp.Name(), s.path())
}

// Clear removes the stored token. A missing file is fine.
func (s Store) Clear() error {
	err := os.Remove(s.path())
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	return err
}
