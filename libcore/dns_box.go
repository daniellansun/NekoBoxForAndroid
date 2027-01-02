// libbox/dns.go

package libcore

import (
	"context"
	"net/netip"
	"strings"
	"sync"
	"syscall"

	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/constant"
	"github.com/sagernet/sing-box/dns"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing/common"
	E "github.com/sagernet/sing/common/exceptions"
	M "github.com/sagernet/sing/common/metadata"

	mDNS "github.com/miekg/dns"
)

var rawQueryFunc func(networkHandle int64, request []byte) ([]byte, error)

type LocalDNSTransport interface {
	Raw() bool
	NetworkHandle() int64
	Lookup(ctx *ExchangeContext, network string, domain string) error
	Exchange(ctx *ExchangeContext, message []byte) error
}

// gLocalDNSTransport uses the adapter.DNSTransport interface directly so an unset
// transport is a true nil interface rather than a typed-nil *platformLocalDNSTransport.
var gLocalDNSTransport adapter.DNSTransport

type platformLocalDNSTransport struct {
	dns.TransportAdapter
	iif LocalDNSTransport
	raw bool
}

func newPlatformTransport(iif LocalDNSTransport, tag string, options option.LocalDNSServerOptions) adapter.DNSTransport {
	if iif == nil {
		return nil
	}
	return &platformLocalDNSTransport{
		TransportAdapter: dns.NewTransportAdapterWithLocalOptions(constant.DNSTypeLocal, tag, options),
		iif:              iif,
		raw:              iif.Raw(),
	}
}

func (p *platformLocalDNSTransport) Start(stage adapter.StartStage) error {
	return nil
}

func (p *platformLocalDNSTransport) Close() error {
	return nil
}

func (p *platformLocalDNSTransport) Exchange(ctx context.Context, message *mDNS.Msg) (*mDNS.Msg, error) {
	if message == nil {
		return nil, E.New("empty dns message")
	}
	if p.raw && rawQueryFunc != nil {
		// Raw - Android 10 及以上才有

		messageBytes, err := message.Pack()
		if err != nil {
			return nil, err
		}
		msg, err := rawQueryFunc(p.iif.NetworkHandle(), messageBytes)
		if err != nil {
			return nil, err
		}
		responseMessage := new(mDNS.Msg)
		err = responseMessage.Unpack(msg)
		if err != nil {
			return nil, err
		}
		return responseMessage, nil
	}

	// Lookup - Android 10 以下
	if len(message.Question) == 0 {
		return nil, E.New("empty dns question")
	}

	question := message.Question[0]
	var network string
	switch question.Qtype {
	case mDNS.TypeA:
		network = "ip4"
	case mDNS.TypeAAAA:
		network = "ip6"
	default:
		return nil, E.New("only IP queries are supported by current version of Android")
	}

	response := &ExchangeContext{
		context: ctx,
		doneCh:  make(chan struct{}),
	}

	if err := p.iif.Lookup(response, network, question.Name); err != nil {
		response.complete(nil)
		return nil, err
	}
	select {
	case <-response.doneCh:
	case <-ctx.Done():
		return nil, ctx.Err()
	}
	if response.error != nil {
		return nil, response.error
	}
	return dns.FixedResponse(message.Id, question, response.addresses, constant.DefaultDNSTTL), nil
}

type Func interface {
	Invoke() error
}

type ExchangeContext struct {
	context   context.Context
	message   mDNS.Msg
	addresses []netip.Addr
	error     error
	doneCh    chan struct{}
	doneOnce  sync.Once
	cancelMu  sync.Mutex
	stops     []func() bool
	finished  bool
}

func (c *ExchangeContext) complete(fn func()) {
	c.doneOnce.Do(func() {
		if fn != nil {
			fn()
		}
		if c.doneCh != nil {
			close(c.doneCh)
		}
	})
	c.stopCancels()
}

func (c *ExchangeContext) stopCancels() {
	c.cancelMu.Lock()
	c.finished = true
	stops := c.stops
	c.stops = nil
	c.cancelMu.Unlock()
	for _, stop := range stops {
		stop()
	}
}

func (c *ExchangeContext) OnCancel(callback Func) {
	if callback == nil || c.context == nil {
		return
	}
	c.cancelMu.Lock()
	if c.finished {
		c.cancelMu.Unlock()
		return
	}
	stop := context.AfterFunc(c.context, func() {
		_ = callback.Invoke()
	})
	c.stops = append(c.stops, stop)
	c.cancelMu.Unlock()
}

func (c *ExchangeContext) Success(result string) {
	c.complete(func() {
		c.addresses = common.Map(common.Filter(strings.Split(result, "\n"), func(it string) bool {
			return !common.IsEmpty(it)
		}), func(it string) netip.Addr {
			return M.ParseSocksaddrHostPort(it, 0).Unwrap().Addr
		})
	})
}

func (c *ExchangeContext) RawSuccess(result []byte) {
	c.complete(func() {
		err := c.message.Unpack(result)
		if err != nil {
			c.error = E.Cause(err, "parse response")
		}
	})
}

func (c *ExchangeContext) ErrorCode(code int32) {
	c.complete(func() {
		c.error = dns.RcodeError(code)
	})
}

func (c *ExchangeContext) ErrnoCode(code int32) {
	c.complete(func() {
		c.error = syscall.Errno(code)
	})
}
