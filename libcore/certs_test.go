package libcore

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"errors"
	"math/big"
	"sync"
	"testing"
	"time"
)

func generateTestCAPEM(t *testing.T, commonName string) (*x509.Certificate, []byte) {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatalf("generate key: %v", err)
	}
	tmpl := &x509.Certificate{
		SerialNumber:          big.NewInt(1),
		Subject:               pkix.Name{CommonName: commonName},
		NotBefore:             time.Now().Add(-time.Hour),
		NotAfter:              time.Now().Add(time.Hour),
		KeyUsage:              x509.KeyUsageCertSign | x509.KeyUsageDigitalSignature,
		BasicConstraintsValid: true,
		IsCA:                  true,
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatalf("create cert: %v", err)
	}
	cert, err := x509.ParseCertificate(der)
	if err != nil {
		t.Fatalf("parse cert: %v", err)
	}
	pemBytes := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})
	return cert, pemBytes
}

func saveCertsGlobals(t *testing.T) {
	t.Helper()
	// Ensure crypto/x509's sync.Once has run before snapshotting systemRoots.
	_, _ = x509.SystemCertPool()
	origRoots := systemRoots
	origPoolFn := systemCertPoolFunc
	t.Cleanup(func() {
		systemRootsUpdateMu.Lock()
		systemRoots = origRoots
		systemCertPoolFunc = origPoolFn
		systemRootsUpdateMu.Unlock()
	})
}

func TestCertsUpdateRootCACerts(t *testing.T) {
	saveCertsGlobals(t)

	t.Run("invalid PEM leaves systemRoots unchanged", func(t *testing.T) {
		before := systemRoots
		updateRootCACerts([]byte("not a valid certificate"))
		if systemRoots != before {
			t.Fatal("systemRoots should remain unchanged on invalid PEM")
		}
	})

	t.Run("valid PEM replaces systemRoots and verifies signed cert", func(t *testing.T) {
		caCert, caPEM := generateTestCAPEM(t, "NekoBox Test Root CA")
		updateRootCACerts(caPEM)

		pool, err := x509.SystemCertPool()
		if err != nil {
			t.Fatalf("SystemCertPool failed: %v", err)
		}
		if _, err := caCert.Verify(x509.VerifyOptions{Roots: pool}); err != nil {
			t.Fatalf("expected custom CA cert to verify against updated pool: %v", err)
		}
	})

	t.Run("handles SystemCertPool error and still installs valid PEM", func(t *testing.T) {
		caCert, caPEM := generateTestCAPEM(t, "NekoBox Fallback Root CA")
		origPoolFn := systemCertPoolFunc
		systemCertPoolFunc = func() (*x509.CertPool, error) {
			return nil, errors.New("simulated system cert pool error")
		}
		t.Cleanup(func() {
			systemCertPoolFunc = origPoolFn
		})

		updateRootCACerts(caPEM)
		if systemRoots == nil {
			t.Fatal("systemRoots should be installed even when SystemCertPool returns error")
		}
		if _, err := caCert.Verify(x509.VerifyOptions{Roots: systemRoots}); err != nil {
			t.Fatalf("expected custom CA cert to verify against installed systemRoots: %v", err)
		}
	})

	t.Run("concurrent updates are race-free", func(t *testing.T) {
		_, caPEM1 := generateTestCAPEM(t, "Concurrent Root 1")
		_, caPEM2 := generateTestCAPEM(t, "Concurrent Root 2")

		var wg sync.WaitGroup
		for i := 0; i < 8; i++ {
			wg.Add(1)
			go func(idx int) {
				defer wg.Done()
				if idx%2 == 0 {
					updateRootCACerts(caPEM1)
				} else {
					updateRootCACerts(caPEM2)
				}
			}(i)
		}
		wg.Wait()

		if systemRoots == nil {
			t.Fatal("systemRoots should be non-nil after concurrent updates")
		}
	})
}
