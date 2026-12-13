// Command bugeye-mcp is a stdio MCP server that lets an AI agent read a running
// app through Bugeye's AI bridge (spec/bridge.md).
package main

import (
	"context"
	"fmt"
	"io"
	"os"
	"os/signal"
	"strings"
	"time"

	"github.com/modelcontextprotocol/go-sdk/mcp"
	"golang.org/x/term"

	"github.com/bugeye-dev/bugeye/mcp/internal/discover"
	"github.com/bugeye-dev/bugeye/mcp/internal/token"
	"github.com/bugeye-dev/bugeye/mcp/internal/tools"
)

var version = "dev"

func main() {
	os.Exit(run(os.Args[1:], os.Stdin, os.Stdout, os.Stderr))
}

func run(args []string, in *os.File, out, errw io.Writer) int {
	store, err := token.DefaultStore()
	if err != nil {
		fmt.Fprintln(errw, "bugeye-mcp:", err)
		return 1
	}
	switch {
	case len(args) == 0:
		return serve(store, errw)
	case args[0] == "version":
		fmt.Fprintln(out, version)
		return 0
	case args[0] == "token" && len(args) == 2 && args[1] == "set":
		return tokenSet(store, in, out, errw)
	case args[0] == "token" && len(args) == 2 && args[1] == "clear":
		if err := store.Clear(); err != nil {
			fmt.Fprintln(errw, "bugeye-mcp:", err)
			return 1
		}
		fmt.Fprintln(out, "Token removed.")
		return 0
	}
	fmt.Fprintln(errw, "usage: bugeye-mcp [token set|token clear|version]")
	return 2
}

// serve speaks MCP on stdin/stdout. Logs would corrupt the stream, so errors go to stderr only.
func serve(store token.Store, errw io.Writer) int {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt)
	defer stop()
	finder := discover.NewDefault()
	defer func() {
		cctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		finder.Close(cctx)
	}()
	srv := tools.New(tools.Config{
		Finder:  finder,
		Token:   tools.TokenFromStore(store),
		Version: version,
	})
	if err := srv.Run(ctx, &mcp.StdioTransport{}); err != nil && ctx.Err() == nil {
		fmt.Fprintln(errw, "bugeye-mcp:", err)
		return 1
	}
	return 0
}

// The token is read from stdin, never argv, so it stays out of shell history.
func tokenSet(store token.Store, in *os.File, out, errw io.Writer) int {
	var raw string
	if term.IsTerminal(int(in.Fd())) {
		fmt.Fprint(errw, "Paste the token from Bugeye Settings > AI bridge: ")
		b, err := term.ReadPassword(int(in.Fd()))
		fmt.Fprintln(errw)
		if err != nil {
			fmt.Fprintln(errw, "bugeye-mcp:", err)
			return 1
		}
		raw = string(b)
	} else {
		b, err := io.ReadAll(io.LimitReader(in, 4096))
		if err != nil {
			fmt.Fprintln(errw, "bugeye-mcp:", err)
			return 1
		}
		raw = strings.TrimSpace(string(b))
	}
	if err := store.Set(raw); err != nil {
		fmt.Fprintln(errw, "bugeye-mcp:", err)
		return 1
	}
	fmt.Fprintln(out, "Token saved.")
	return 0
}
