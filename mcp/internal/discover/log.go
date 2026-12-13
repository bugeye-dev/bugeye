package discover

import (
	"io"
	"log"
)

// mdns logs to stderr by default; stdout belongs to MCP and stderr is noise.
func discardLogger() *log.Logger { return log.New(io.Discard, "", 0) }
