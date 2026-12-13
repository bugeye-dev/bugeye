package token

import (
	"errors"
	"os"
	"runtime"
	"testing"
)

func TestSetGetClear(t *testing.T) {
	t.Setenv(envVar, "")
	s := Store{Dir: t.TempDir() + "/bugeye"}
	if _, err := s.Get(); !errors.Is(err, ErrMissing) {
		t.Fatalf("want ErrMissing, got %v", err)
	}
	if err := s.Set("  abc123 \n"); err != nil {
		t.Fatal(err)
	}
	got, err := s.Get()
	if err != nil || got != "abc123" {
		t.Fatalf("got %q, %v", got, err)
	}
	if runtime.GOOS != "windows" {
		fi, err := os.Stat(s.path())
		if err != nil {
			t.Fatal(err)
		}
		if fi.Mode().Perm() != 0o600 {
			t.Fatalf("mode %v", fi.Mode().Perm())
		}
	}
	if err := s.Clear(); err != nil {
		t.Fatal(err)
	}
	if _, err := s.Get(); !errors.Is(err, ErrMissing) {
		t.Fatalf("want ErrMissing after clear, got %v", err)
	}
	if err := s.Clear(); err != nil {
		t.Fatalf("clearing twice: %v", err)
	}
}

func TestEnvWins(t *testing.T) {
	s := Store{Dir: t.TempDir()}
	if err := s.Set("stored"); err != nil {
		t.Fatal(err)
	}
	t.Setenv(envVar, "fromenv")
	if got, _ := s.Get(); got != "fromenv" {
		t.Fatalf("got %q", got)
	}
}

func TestSetRejectsEmpty(t *testing.T) {
	if err := (Store{Dir: t.TempDir()}).Set(" \n"); err == nil {
		t.Fatal("expected error")
	}
}
