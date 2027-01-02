package libcore

import "testing"

func TestFixWrapString(t *testing.T) {
	cases := []struct {
		name string
		in   string
	}{
		{name: "empty", in: ""},
		{name: "ascii", in: "hello-world"},
		{name: "unicode", in: "你好🌍"},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			box := wrapString(tc.in)
			if box == nil {
				t.Fatal("wrapString returned nil")
			}
			if box.Value != tc.in {
				t.Fatalf("got %q, want %q", box.Value, tc.in)
			}
		})
	}
}
