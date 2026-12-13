// Package discover finds running Bugeye bridges: Android through adb forward,
// iOS simulators on loopback, iOS devices through Bonjour.
package discover

import (
	"context"
	"fmt"
	"net"
	"os/exec"
	"strconv"
	"strings"
	"time"

	"github.com/hashicorp/mdns"
)

const (
	// BasePort is the bridge's default port; it tries up to LastPort if busy.
	BasePort = 47831
	LastPort = 47840
	service  = "_bugeye._tcp"
)

// Candidate is a place a bridge may be listening. Not yet checked with /v1/info.
type Candidate struct {
	ID      string `json:"id"`   // android:<serial>, sim:<port>, bonjour:<host>:<port>
	Kind    string `json:"kind"` // android, simulator, bonjour
	BaseURL string `json:"baseUrl"`
}

// Finder lists candidates, plus notes about sources that could not be used.
type Finder interface {
	Find(ctx context.Context) ([]Candidate, []string)
}

// Default finds devices on this machine. Its hooks exist so tests need no adb or network.
type Default struct {
	Adb   func(ctx context.Context, args ...string) ([]byte, error)
	Open  func(ctx context.Context, port int) bool // is something listening on loopback:port
	Bonjr func(ctx context.Context) ([]Candidate, error)
}

// NewDefault wires the real adb, loopback dial and Bonjour browse.
func NewDefault() *Default {
	return &Default{Adb: runAdb, Open: dialLoopback, Bonjr: browse}
}

func runAdb(ctx context.Context, args ...string) ([]byte, error) {
	ctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	return exec.CommandContext(ctx, "adb", args...).Output()
}

func dialLoopback(ctx context.Context, port int) bool {
	d := net.Dialer{Timeout: 250 * time.Millisecond}
	c, err := d.DialContext(ctx, "tcp", net.JoinHostPort("127.0.0.1", strconv.Itoa(port)))
	if err != nil {
		return false
	}
	c.Close()
	return true
}

func browse(ctx context.Context) ([]Candidate, error) {
	entries := make(chan *mdns.ServiceEntry, 16)
	var out []Candidate
	done := make(chan struct{})
	go func() {
		defer close(done)
		for e := range entries {
			ip := e.AddrV4
			if ip == nil {
				ip = e.AddrV6
			}
			if ip == nil || e.Port == 0 {
				continue
			}
			host := net.JoinHostPort(ip.String(), strconv.Itoa(e.Port))
			out = append(out, Candidate{ID: "bonjour:" + host, Kind: "bonjour", BaseURL: "http://" + host})
		}
	}()
	p := mdns.DefaultParams(service)
	p.Entries = entries
	p.Timeout = 1500 * time.Millisecond
	p.DisableIPv6 = true
	p.Logger = discardLogger()
	err := mdns.Query(p)
	close(entries)
	<-done
	return out, err
}

// Find runs all three sources. Any of them may come back empty.
func (d *Default) Find(ctx context.Context) ([]Candidate, []string) {
	var out []Candidate
	var notes []string

	android, err := d.android(ctx)
	if err != nil {
		notes = append(notes, "Android: "+err.Error())
	}
	out = append(out, android...)

	for p := BasePort; p <= LastPort; p++ {
		if d.Open(ctx, p) {
			out = append(out, Candidate{ID: "sim:" + strconv.Itoa(p), Kind: "simulator", BaseURL: "http://127.0.0.1:" + strconv.Itoa(p)})
		}
	}

	if d.Bonjr != nil {
		b, err := d.Bonjr(ctx)
		if err != nil {
			notes = append(notes, "Bonjour: "+err.Error())
		}
		out = append(out, b...)
	}
	return out, notes
}

// android forwards the bridge port of every attached device to a free local port.
// A fixed local port would clash as soon as two devices are plugged in.
func (d *Default) android(ctx context.Context) ([]Candidate, error) {
	b, err := d.Adb(ctx, "devices")
	if err != nil {
		return nil, fmt.Errorf("adb not available (%v)", firstLine(err.Error()))
	}
	// Reuse a forward from an earlier run instead of piling up new ones.
	existing := map[string]int{}
	if l, err := d.Adb(ctx, "forward", "--list"); err == nil {
		existing = ParseForwards(string(l))
	}
	var out []Candidate
	for _, serial := range ParseDevices(string(b)) {
		if port, ok := existing[serial]; ok {
			out = append(out, Candidate{ID: "android:" + serial, Kind: "android", BaseURL: "http://127.0.0.1:" + strconv.Itoa(port)})
			continue
		}
		fw, err := d.Adb(ctx, "-s", serial, "forward", "tcp:0", "tcp:"+strconv.Itoa(BasePort))
		if err != nil {
			continue
		}
		port, err := strconv.Atoi(strings.TrimSpace(string(fw)))
		if err != nil || port <= 0 {
			continue
		}
		out = append(out, Candidate{ID: "android:" + serial, Kind: "android", BaseURL: "http://127.0.0.1:" + strconv.Itoa(port)})
	}
	return out, nil
}

// ParseDevices returns serials in state "device" from `adb devices` output.
func ParseDevices(s string) []string {
	var out []string
	for _, line := range strings.Split(s, "\n") {
		f := strings.Fields(line)
		if len(f) == 2 && f[1] == "device" {
			out = append(out, f[0])
		}
	}
	return out
}

// ParseForwards maps serial to local port for forwards to the bridge port,
// from `adb forward --list` lines like "emu-1 tcp:41234 tcp:47831".
func ParseForwards(s string) map[string]int {
	out := map[string]int{}
	for _, line := range strings.Split(s, "\n") {
		f := strings.Fields(line)
		if len(f) != 3 || f[2] != "tcp:"+strconv.Itoa(BasePort) || !strings.HasPrefix(f[1], "tcp:") {
			continue
		}
		if p, err := strconv.Atoi(strings.TrimPrefix(f[1], "tcp:")); err == nil && p > 0 {
			out[f[0]] = p
		}
	}
	return out
}

func firstLine(s string) string {
	if i := strings.IndexByte(s, '\n'); i >= 0 {
		return s[:i]
	}
	return s
}
