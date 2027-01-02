package libcore

import (
	"encoding/hex"
	"testing"
)

func TestCryptoSha1AndSha256Hex(t *testing.T) {
	cases := []struct {
		name       string
		input      []byte
		wantSha1   string
		wantSha256 string
	}{
		{
			name:       "empty",
			input:      nil,
			wantSha1:   "da39a3ee5e6b4b0d3255bfef95601890afd80709",
			wantSha256: "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
		},
		{
			name:       "abc",
			input:      []byte("abc"),
			wantSha1:   "a9993e364706816aba3e25717850c26c9cd0d89d",
			wantSha256: "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
		},
		{
			name:       "nist_two_block",
			input:      []byte("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
			wantSha1:   "84983e441c3bd26ebaae4aa1f95129e5e54670f1",
			wantSha256: "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			gotSha1 := Sha1(tc.input)
			if len(gotSha1) != 20 {
				t.Fatalf("Sha1 length = %d, want 20", len(gotSha1))
			}
			if gotHex := hex.EncodeToString(gotSha1); gotHex != tc.wantSha1 {
				t.Fatalf("Sha1(%x) = %s, want %s", tc.input, gotHex, tc.wantSha1)
			}

			gotSha256 := Sha256Hex(tc.input)
			if gotSha256 != tc.wantSha256 {
				t.Fatalf("Sha256Hex(%x) = %s, want %s", tc.input, gotSha256, tc.wantSha256)
			}
		})
	}
}
