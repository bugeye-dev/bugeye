// Package discover finds running Bugeye bridges: Android through adb forward,
// iOS simulators on loopback, iOS devices through Bonjour.
package discover

import (
	"context"
	"fmt"
	"net"
	"net/http"
	"os/exec"
	"strconv"
	"strings"
	"sync"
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
	Open  func(ctx context.Context, port int) bool       // is something listening on loopback:port
	Alive func(ctx context.Context, baseURL string) bool // does it answer HTTP
	Bonjr func(ctx context.Context) ([]Candidate, error)

	mu      sync.Mutex
	created []forward // adb forwards this process made, removed by Close
}

type forward struct {
	serial string
	local  int
}

// NewDefault wires the real adb, loopback dial and Bonjour browse.
func NewDefault() *Default {
	return &Default{Adb: runAdb, Open: dialLoopback, Alive: httpAlive, Bonjr: browse}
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

var probeClient = &http.Client{Transport: func() *http.Transport {
	t := http.DefaultTransport.(*http.Transport).Clone()
	t.Proxy = nil // never via a proxy
	return t
}()}

// httpAlive sends a tokenless request: a live bridge answers 401, a dead
// forward drops the connection.
func httpAlive(ctx context.Context, base string) bool {
	ctx, cancel := context.WithTimeout(ctx, 800*time.Millisecond)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, base+"/v1/info", nil)
	if err != nil {
		return false
	}
	resp, err := probeClient.Do(req)
	if err != nil {
		return false
	}
	resp.Body.Close()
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

// android forwards every bridge port (47831-47840) of each attached device to
// a free local port and keeps the ones that answer HTTP. A fixed local port
// would clash as soon as two devices are plugged in.
func (d *Default) android(ctx context.Context) ([]Candidate, error) {
	b, err := d.Adb(ctx, "devices")
	if err != nil {
		return nil, fmt.Errorf("adb not available (%v)", firstLine(err.Error()))
	}
	// Reuse forwards from an earlier run instead of piling up new ones.
	existing := map[string]map[int]int{}
	if l, err := d.Adb(ctx, "forward", "--list"); err == nil {
		existing = ParseForwards(string(l))
	}
	var out []Candidate
	for _, serial := range ParseDevices(string(b)) {
		first := true
		for remote := BasePort; remote <= LastPort; remote++ {
			local, reused := existing[serial][remote]
			if !reused {
				fw, err := d.Adb(ctx, "-s", serial, "forward", "tcp:0", "tcp:"+strconv.Itoa(remote))
				if err != nil {
					continue
				}
				local, err = strconv.Atoi(strings.TrimSpace(string(fw)))
				if err != nil || local <= 0 {
					continue
				}
			}
			if !reused {
				d.mu.Lock()
				d.created = append(d.created, forward{serial, local})
				d.mu.Unlock()
			}
			base := "http://127.0.0.1:" + strconv.Itoa(local)
			if !d.Alive(ctx, base) {
				// adb forwards happily to a closed port; drop the ones we made for nothing.
				if !reused {
					d.removeForward(ctx, serial, local)
				}
				continue
			}
			id := "android:" + serial
			if !first {
				id += ":" + strconv.Itoa(remote)
			}
			first = false
			out = append(out, Candidate{ID: id, Kind: "android", BaseURL: base})
		}
	}
	return out, nil
}

func (d *Default) removeForward(ctx context.Context, serial string, local int) {
	d.Adb(ctx, "-s", serial, "forward", "--remove", "tcp:"+strconv.Itoa(local))
	d.mu.Lock()
	defer d.mu.Unlock()
	for i, f := range d.created {
		if f.serial == serial && f.local == local {
			d.created = append(d.created[:i], d.created[i+1:]...)
			break
		}
	}
}

// Close removes the adb forwards this process created, so a device bridge is
// not left reachable on host loopback after we exit.
func (d *Default) Close(ctx context.Context) {
	d.mu.Lock()
	left := append([]forward(nil), d.created...)
	d.mu.Unlock()
	for _, f := range left {
		d.removeForward(ctx, f.serial, f.local)
	}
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

// ParseForwards maps serial to remote bridge port to local port, from
// `adb forward --list` lines like "emu-1 tcp:41234 tcp:47831".
func ParseForwards(s string) map[string]map[int]int {
	out := map[string]map[int]int{}
	for _, line := range strings.Split(s, "\n") {
		f := strings.Fields(line)
		if len(f) != 3 || !strings.HasPrefix(f[1], "tcp:") || !strings.HasPrefix(f[2], "tcp:") {
			continue
		}
		local, err1 := strconv.Atoi(strings.TrimPrefix(f[1], "tcp:"))
		remote, err2 := strconv.Atoi(strings.TrimPrefix(f[2], "tcp:"))
		if err1 != nil || err2 != nil || local <= 0 || remote < BasePort || remote > LastPort {
			continue
		}
		if out[f[0]] == nil {
			out[f[0]] = map[int]int{}
		}
		out[f[0]][remote] = local
	}
	return out
}

func firstLine(s string) string {
	if i := strings.IndexByte(s, '\n'); i >= 0 {
		return s[:i]
	}
	return s
}
