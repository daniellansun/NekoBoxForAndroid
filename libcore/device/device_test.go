package device

import (
	"errors"
	"runtime"
	"strings"
	"testing"
	"time"
)

func TestGoDebug(t *testing.T) {
	orig := DebugFunc
	t.Cleanup(func() { DebugFunc = orig })

	// Nil DebugFunc should be a safe no-op.
	DebugFunc = nil
	GoDebug("ignored")

	// Non-nil DebugFunc should run asynchronously with the passed argument.
	ch := make(chan interface{}, 1)
	DebugFunc = func(v interface{}) {
		ch <- v
	}
	GoDebug("hello-debug")
	select {
	case got := <-ch:
		if got != "hello-debug" {
			t.Fatalf("expected hello-debug, got %v", got)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("timed out waiting for GoDebug callback")
	}
}

func TestDeferPanicToError(t *testing.T) {
	// No panic: callback must not be called.
	called := false
	func() {
		defer DeferPanicToError("no-panic", func(err error) {
			called = true
		})
	}()
	if called {
		t.Fatal("onError should not be called when no panic occurs")
	}

	// Panic with nil onError: must still recover without crashing.
	func() {
		defer DeferPanicToError("nil-handler", nil)
		panic("boom")
	}()

	// Panic with string error.
	var gotErr error
	func() {
		defer DeferPanicToError("str-op", func(err error) {
			gotErr = err
		})
		panic("something broke")
	}()
	if gotErr == nil {
		t.Fatal("expected error from recovered panic")
	}
	if !strings.Contains(gotErr.Error(), "str-op panic: something broke\n") {
		t.Fatalf("unexpected error format: %q", gotErr.Error())
	}

	// Regression test: non-string, non-error panic values (e.g. int) must format cleanly without %!s(...).
	gotErr = nil
	func() {
		defer DeferPanicToError("int-op", func(err error) {
			gotErr = err
		})
		panic(42)
	}()
	if gotErr == nil {
		t.Fatal("expected error from recovered int panic")
	}
	if strings.Contains(gotErr.Error(), "%!s") {
		t.Fatalf("panic value formatted with %%s verb bug: %q", gotErr.Error())
	}
	if !strings.Contains(gotErr.Error(), "int-op panic: 42\n") {
		t.Fatalf("expected clean int formatting, got: %q", gotErr.Error())
	}

	// Panic with error value.
	gotErr = nil
	func() {
		defer DeferPanicToError("err-op", func(err error) {
			gotErr = err
		})
		panic(errors.New("wrapped failure"))
	}()
	if gotErr == nil || !strings.Contains(gotErr.Error(), "err-op panic: wrapped failure\n") {
		t.Fatalf("unexpected error panic output: %v", gotErr)
	}
}

func TestNumUDPWorkers(t *testing.T) {
	prev := runtime.GOMAXPROCS(0)
	t.Cleanup(func() { runtime.GOMAXPROCS(prev) })

	// Below floor of 4 -> returns 4.
	runtime.GOMAXPROCS(2)
	if got := NumUDPWorkers(); got != 4 {
		t.Fatalf("GOMAXPROCS=2: expected 4, got %d", got)
	}

	// Exact boundary 4 -> returns 4.
	runtime.GOMAXPROCS(4)
	if got := NumUDPWorkers(); got != 4 {
		t.Fatalf("GOMAXPROCS=4: expected 4, got %d", got)
	}

	// Above floor of 4 -> returns GOMAXPROCS.
	runtime.GOMAXPROCS(8)
	if got := NumUDPWorkers(); got != 8 {
		t.Fatalf("GOMAXPROCS=8: expected 8, got %d", got)
	}
}
