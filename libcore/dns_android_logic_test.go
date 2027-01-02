package libcore

import (
	"bytes"
	"context"
	"errors"
	"os"
	"strings"
	"testing"
	"time"

	"golang.org/x/sys/unix"
)

func TestDnsAndroidRawQueryLogic(t *testing.T) {
	baseTime := time.Unix(1700000000, 0)

	t.Run("empty payload rejected before resNSend", func(t *testing.T) {
		sendCalled := false
		ops := androidDNSOps{
			resNSend: func(uint64, []byte) int {
				sendCalled = true
				return 10
			},
		}
		if _, err := executeAndroidRawDNSQuery(ops, 1, nil); err == nil {
			t.Fatal("expected error for empty payload")
		}
		if sendCalled {
			t.Fatal("resNSend should not be called on empty payload")
		}
	})

	t.Run("negative fd maps to unix.Errno without closing fd", func(t *testing.T) {
		closed := false
		ops := androidDNSOps{
			resNSend: func(network uint64, msg []byte) int {
				if network != 42 {
					t.Errorf("network = %d, want 42", network)
				}
				return -int(unix.ENETUNREACH)
			},
			closeFn: func(int) error {
				closed = true
				return nil
			},
		}
		_, err := executeAndroidRawDNSQuery(ops, 42, []byte{1, 2, 3})
		if !errors.Is(err, unix.ENETUNREACH) {
			t.Fatalf("got err %v, want ENETUNREACH", err)
		}
		if closed {
			t.Fatal("closeFn should not be called when resNSend fails")
		}
	})

	t.Run("EINTR retries poll with decreasing remaining timeout and succeeds", func(t *testing.T) {
		now := baseTime
		pollCalls := 0
		var timeouts []int
		closed := false
		wantResp := []byte{0x12, 0x34, 0x81, 0x80}

		ops := androidDNSOps{
			resNSend: func(uint64, []byte) int { return 7 },
			nowFn:    func() time.Time { return now },
			timeout:  5 * time.Second,
			bufSize:  16,
			pollFn: func(fds []unix.PollFd, timeout int) (int, error) {
				pollCalls++
				timeouts = append(timeouts, timeout)
				if len(fds) != 1 || fds[0].Fd != 7 {
					t.Fatalf("unexpected poll fds: %+v", fds)
				}
				if pollCalls == 1 {
					now = now.Add(1200 * time.Millisecond)
					return 0, unix.EINTR
				}
				return 1, nil
			},
			closeFn: func(int) error {
				closed = true
				return nil
			},
			resNResult: func(fd int, resp []byte) (int, int) {
				if fd != 7 {
					t.Errorf("fd = %d, want 7", fd)
				}
				copy(resp, wantResp)
				return 0, len(wantResp)
			},
		}

		got, err := executeAndroidRawDNSQuery(ops, 0, []byte{0xaa})
		if err != nil {
			t.Fatalf("unexpected error: %v", err)
		}
		if !bytes.Equal(got, wantResp) {
			t.Fatalf("got %x, want %x", got, wantResp)
		}
		if pollCalls != 2 {
			t.Fatalf("pollCalls = %d, want 2", pollCalls)
		}
		if timeouts[0] != 5000 || timeouts[1] != 3800 {
			t.Fatalf("timeouts = %v, want [5000 3800]", timeouts)
		}
		if closed {
			t.Fatal("closeFn must not be called when resNResult handles fd")
		}
	})

	t.Run("EINTR past deadline closes fd and returns DeadlineExceeded", func(t *testing.T) {
		now := baseTime
		closedFd := -1
		ops := androidDNSOps{
			resNSend: func(uint64, []byte) int { return 9 },
			nowFn:    func() time.Time { return now },
			timeout:  time.Second,
			bufSize:  16,
			pollFn: func([]unix.PollFd, int) (int, error) {
				now = now.Add(2 * time.Second)
				return 0, unix.EINTR
			},
			closeFn: func(fd int) error {
				closedFd = fd
				return nil
			},
		}
		_, err := executeAndroidRawDNSQuery(ops, 0, []byte{0x01})
		if !errors.Is(err, context.DeadlineExceeded) {
			t.Fatalf("got %v, want DeadlineExceeded", err)
		}
		if closedFd != 9 {
			t.Fatalf("closedFd = %d, want 9", closedFd)
		}
	})

	t.Run("non-EINTR poll error closes fd and returns error", func(t *testing.T) {
		closedFd := -1
		ops := androidDNSOps{
			resNSend: func(uint64, []byte) int { return 11 },
			nowFn:    func() time.Time { return baseTime },
			timeout:  time.Second,
			bufSize:  16,
			pollFn: func([]unix.PollFd, int) (int, error) {
				return -1, unix.EBADF
			},
			closeFn: func(fd int) error {
				closedFd = fd
				return nil
			},
		}
		_, err := executeAndroidRawDNSQuery(ops, 0, []byte{0x01})
		if !errors.Is(err, unix.EBADF) {
			t.Fatalf("got %v, want EBADF", err)
		}
		if closedFd != 11 {
			t.Fatalf("closedFd = %d, want 11", closedFd)
		}
	})

	t.Run("poll timeout nReady==0 closes fd and returns DeadlineExceeded", func(t *testing.T) {
		closedFd := -1
		ops := androidDNSOps{
			resNSend: func(uint64, []byte) int { return 12 },
			nowFn:    func() time.Time { return baseTime },
			timeout:  time.Second,
			bufSize:  16,
			pollFn: func([]unix.PollFd, int) (int, error) {
				return 0, nil
			},
			closeFn: func(fd int) error {
				closedFd = fd
				return nil
			},
		}
		_, err := executeAndroidRawDNSQuery(ops, 0, []byte{0x01})
		if !errors.Is(err, context.DeadlineExceeded) {
			t.Fatalf("got %v, want DeadlineExceeded", err)
		}
		if closedFd != 12 {
			t.Fatalf("closedFd = %d, want 12", closedFd)
		}
	})

	t.Run("resNResult negative, zero, and truncated > len(response) errors", func(t *testing.T) {
		makeOps := func(retN int) androidDNSOps {
			return androidDNSOps{
				resNSend:   func(uint64, []byte) int { return 15 },
				nowFn:      func() time.Time { return baseTime },
				timeout:    time.Second,
				bufSize:    8,
				pollFn:     func([]unix.PollFd, int) (int, error) { return 1, nil },
				closeFn:    func(int) error { t.Fatal("unexpected closeFn after resNResult"); return nil },
				resNResult: func(int, []byte) (int, int) { return 0, retN },
			}
		}

		if _, err := executeAndroidRawDNSQuery(makeOps(-int(unix.ETIMEDOUT)), 0, []byte{1}); !errors.Is(err, unix.ETIMEDOUT) {
			t.Fatalf("got %v, want ETIMEDOUT", err)
		}
		if _, err := executeAndroidRawDNSQuery(makeOps(0), 0, []byte{1}); !errors.Is(err, os.ErrInvalid) {
			t.Fatalf("got %v, want os.ErrInvalid", err)
		}
		// Regression: previously response[:n] panicked when n > len(response).
		if _, err := executeAndroidRawDNSQuery(makeOps(100), 0, []byte{1}); err == nil || !strings.Contains(err.Error(), "truncated") {
			t.Fatalf("expected truncated error for n > bufSize, got %v", err)
		}
	})
}
