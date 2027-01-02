package libcore

import (
	"context"
	"errors"
	"fmt"
	"os"
	"time"

	"golang.org/x/sys/unix"
)

const (
	androidDNSQueryTimeout = 5 * time.Second
	androidDNSResponseSize = 8192
)

type androidDNSOps struct {
	resNSend   func(network uint64, msg []byte) int
	resNResult func(fd int, resp []byte) (rcode int, n int)
	pollFn     func(fds []unix.PollFd, timeout int) (int, error)
	closeFn    func(fd int) error
	nowFn      func() time.Time
	timeout    time.Duration
	bufSize    int
}

func executeAndroidRawDNSQuery(ops androidDNSOps, networkHandle int64, request []byte) ([]byte, error) {
	if len(request) == 0 {
		return nil, errors.New("empty payload")
	}

	fd := ops.resNSend(uint64(networkHandle), request)
	if fd < 0 {
		return nil, unix.Errno(-fd)
	}

	deadline := ops.nowFn().Add(ops.timeout)
	pfds := []unix.PollFd{{Fd: int32(fd), Events: unix.POLLIN | unix.POLLERR}}
	for {
		remaining := deadline.Sub(ops.nowFn())
		if remaining <= 0 {
			_ = ops.closeFn(fd)
			return nil, context.DeadlineExceeded
		}
		timeoutMs := int((remaining + time.Millisecond - 1) / time.Millisecond)
		nReady, err := ops.pollFn(pfds, timeoutMs)
		if err != nil {
			if errors.Is(err, unix.EINTR) {
				continue
			}
			_ = ops.closeFn(fd)
			return nil, err
		}
		if nReady == 0 {
			_ = ops.closeFn(fd)
			return nil, context.DeadlineExceeded
		}
		break
	}

	response := make([]byte, ops.bufSize)
	// Per Android NDK <android/multinetwork.h>, android_res_nresult always closes fd.
	_, n := ops.resNResult(fd, response)
	if n < 0 {
		return nil, unix.Errno(-n)
	}
	if n == 0 {
		return nil, os.ErrInvalid
	}
	if n > len(response) {
		return nil, fmt.Errorf("dns response truncated: %d > %d", n, len(response))
	}
	return response[:n], nil
}
