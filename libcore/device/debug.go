package device

import (
	"fmt"
	"runtime/debug"
)

var DebugFunc func(interface{})

func GoDebug(any interface{}) {
	if fn := DebugFunc; fn != nil {
		go fn(any)
	}
}

func DeferPanicToError(name string, onError func(error)) {
	if r := recover(); r != nil {
		if onError != nil {
			s := fmt.Errorf("%s panic: %v\n%s", name, r, string(debug.Stack()))
			onError(s)
		}
	}
}
