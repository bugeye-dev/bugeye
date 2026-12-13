package discover

import (
	"context"
	"errors"
	"reflect"
	"strings"
	"testing"
)

func TestParseDevices(t *testing.T) {
	out := "List of devices attached\nemulator-5554\tdevice\nR58M\tunauthorized\nabc\toffline\n0123\tdevice\n\n"
	want := []string{"emulator-5554", "0123"}
	if got := ParseDevices(out); !reflect.DeepEqual(got, want) {
		t.Fatalf("got %v", got)
	}
}

func TestFindAllSources(t *testing.T) {
	var calls []string
	d := &Default{
		Adb: func(_ context.Context, args ...string) ([]byte, error) {
			calls = append(calls, strings.Join(args, " "))
			switch {
			case args[0] == "devices":
				return []byte("List of devices attached\nemu-1\tdevice\n"), nil
			case args[0] == "forward":
				return nil, nil
			case args[len(args)-1] == "tcp:47831":
				return []byte("41231\n"), nil
			case args[len(args)-1] == "tcp:47833":
				return []byte("41233\n"), nil
			}
			return []byte("49999\n"), nil
		},
		// Only the first two bridge ports answer.
		Alive: func(_ context.Context, base string) bool {
			return base == "http://127.0.0.1:41231" || base == "http://127.0.0.1:41233"
		},
		Open: func(_ context.Context, p int) bool { return p == 47832 },
		Bonjr: func(context.Context) ([]Candidate, error) {
			return []Candidate{{ID: "bonjour:10.0.0.5:47831", Kind: "bonjour", BaseURL: "http://10.0.0.5:47831"}}, nil
		},
	}
	got, notes := d.Find(context.Background())
	if len(notes) != 0 {
		t.Fatal(notes)
	}
	ids := []string{}
	for _, c := range got {
		ids = append(ids, c.ID)
	}
	want := []string{"android:emu-1", "android:emu-1:47833", "sim:47832", "bonjour:10.0.0.5:47831"}
	if !reflect.DeepEqual(ids, want) {
		t.Fatalf("got %v", ids)
	}
	if got[0].BaseURL != "http://127.0.0.1:41231" {
		t.Fatal(got[0].BaseURL)
	}
	joined := strings.Join(calls, "|")
	if !strings.Contains(joined, "-s emu-1 forward tcp:0 tcp:47840") {
		t.Fatalf("did not probe the whole range: %s", joined)
	}
	if !strings.Contains(joined, "-s emu-1 forward --remove tcp:49999") {
		t.Fatalf("dead forwards not removed: %s", joined)
	}
}

func TestMissingAdbAndBonjourAreNotes(t *testing.T) {
	d := &Default{
		Adb:   func(context.Context, ...string) ([]byte, error) { return nil, errors.New("exec: \"adb\": not found") },
		Open:  func(context.Context, int) bool { return false },
		Bonjr: func(context.Context) ([]Candidate, error) { return nil, errors.New("no multicast") },
	}
	got, notes := d.Find(context.Background())
	if len(got) != 0 || len(notes) != 2 {
		t.Fatalf("%v %v", got, notes)
	}
}

func TestReusesExistingForward(t *testing.T) {
	d := &Default{
		Adb: func(_ context.Context, args ...string) ([]byte, error) {
			switch args[0] {
			case "devices":
				return []byte("List of devices attached\nemu-1\tdevice\n"), nil
			case "forward":
				return []byte("emu-1 tcp:5555 tcp:47831\nemu-2 tcp:6000 tcp:8080\n"), nil
			}
			return nil, errors.New("no more forwards")
		},
		Alive: func(_ context.Context, base string) bool { return base == "http://127.0.0.1:5555" },
		Open:  func(context.Context, int) bool { return false },
	}
	got, _ := d.Find(context.Background())
	if len(got) != 1 || got[0].BaseURL != "http://127.0.0.1:5555" {
		t.Fatalf("%v", got)
	}
}

func TestCloseRemovesOnlyOwnForwards(t *testing.T) {
	var removed []string
	d := &Default{
		Adb: func(_ context.Context, args ...string) ([]byte, error) {
			switch {
			case args[0] == "devices":
				return []byte("List of devices attached\nemu-1\tdevice\n"), nil
			case args[0] == "forward":
				return []byte("emu-1 tcp:5555 tcp:47831\n"), nil // an older forward, not ours
			case args[len(args)-2] == "--remove":
				removed = append(removed, args[len(args)-1])
				return nil, nil
			case args[len(args)-1] == "tcp:47832":
				return []byte("6001\n"), nil
			}
			return nil, errors.New("closed")
		},
		Alive: func(context.Context, string) bool { return true },
		Open:  func(context.Context, int) bool { return false },
	}
	if got, _ := d.Find(context.Background()); len(got) != 2 {
		t.Fatalf("%v", got)
	}
	d.Close(context.Background())
	if len(removed) != 1 || removed[0] != "tcp:6001" {
		t.Fatalf("removed %v", removed)
	}
}
