//go:build android && cgo

package libcore

/*
#include <stdint.h>
#include <stddef.h>
#include <stdlib.h>
#include <dlfcn.h>

typedef int (*android_res_nsend_t)(uint64_t network, const uint8_t* msg, size_t msglen, int flags);
typedef int (*android_res_nresult_t)(int fd, int* rcode, uint8_t* resp, size_t resp_len);

static int call_android_res_nsend(void* sym, uint64_t network, const uint8_t* msg, size_t msglen, int flags) {
    android_res_nsend_t f = (android_res_nsend_t)sym;
    if (!f) return -1;
    return f(network, msg, msglen, flags);
}

static int call_android_res_nresult(void* sym, int fd, int* rcode, uint8_t* resp, size_t resp_len) {
    android_res_nresult_t f = (android_res_nresult_t)sym;
    if (!f) return -1;
    return f(fd, rcode, resp, resp_len);
}
*/
import "C"

import (
	"time"
	"unsafe"

	"golang.org/x/sys/unix"
)

func init() {
	libname := C.CString("libandroid.so")
	defer C.free(unsafe.Pointer(libname))

	libHandle := C.dlopen(libname, C.int(C.RTLD_NOW))
	if libHandle == nil {
		return
	}

	symNameSend := C.CString("android_res_nsend")
	defer C.free(unsafe.Pointer(symNameSend))
	androidResNSendSym := C.dlsym(libHandle, symNameSend)
	if androidResNSendSym == nil {
		C.dlclose(libHandle)
		return
	}

	symNameResult := C.CString("android_res_nresult")
	defer C.free(unsafe.Pointer(symNameResult))
	androidResNResultSym := C.dlsym(libHandle, symNameResult)
	if androidResNResultSym == nil {
		C.dlclose(libHandle)
		return
	}

	ops := androidDNSOps{
		resNSend: func(network uint64, msg []byte) int {
			if len(msg) == 0 {
				return -int(unix.EINVAL)
			}
			msgPtr := (*C.uint8_t)(unsafe.Pointer(&msg[0]))
			msgLen := C.size_t(len(msg))
			return int(C.call_android_res_nsend(androidResNSendSym, C.uint64_t(network), msgPtr, msgLen, C.int(0)))
		},
		resNResult: func(fd int, resp []byte) (int, int) {
			if len(resp) == 0 {
				return 0, -int(unix.EINVAL)
			}
			respPtr := (*C.uint8_t)(unsafe.Pointer(&resp[0]))
			respLen := C.size_t(len(resp))
			var rcode C.int
			n := C.call_android_res_nresult(androidResNResultSym, C.int(fd), &rcode, respPtr, respLen)
			return int(rcode), int(n)
		},
		pollFn:  unix.Poll,
		closeFn: unix.Close,
		nowFn:   time.Now,
		timeout: androidDNSQueryTimeout,
		bufSize: androidDNSResponseSize,
	}

	// set rawQueryFunc
	rawQueryFunc = func(networkHandle int64, request []byte) ([]byte, error) {
		return executeAndroidRawDNSQuery(ops, networkHandle, request)
	}
}
