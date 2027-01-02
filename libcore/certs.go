package libcore

import (
	"crypto/x509"
	"log"
	"sync"
	_ "unsafe" // for go:linkname
)

//go:linkname systemRoots crypto/x509.systemRoots
var systemRoots *x509.CertPool

var (
	// systemRootsUpdateMu serializes updateRootCACerts calls. Note that Go 1.24's
	// checklinkname does not export crypto/x509.systemRootsMu, so callers should
	// invoke updateRootCACerts during initialization before concurrent TLS usage.
	systemRootsUpdateMu sync.Mutex
	systemCertPoolFunc  = x509.SystemCertPool
)

func updateRootCACerts(pem []byte) {
	roots := x509.NewCertPool()
	if !roots.AppendCertsFromPEM(pem) {
		log.Println("failed to append certificates from pem")
		return
	}
	systemRootsUpdateMu.Lock()
	defer systemRootsUpdateMu.Unlock()
	// Ensure crypto/x509's sync.Once initializes systemRoots before replacing it
	// so a later lazy initSystemRoots() cannot overwrite the custom pool.
	if _, err := systemCertPoolFunc(); err != nil {
		log.Println("failed to load system cert pool:", err)
	}
	systemRoots = roots
	log.Println("external ca.pem was loaded")
}
