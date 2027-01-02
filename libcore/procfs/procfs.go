package procfs

import (
	"bufio"
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"io"
	"net"
	"net/netip"
	"os"
	"path/filepath"
	"strconv"
	"strings"

	N "github.com/sagernet/sing/common/network"
)

var (
	netIndexOfLocal                  = -1
	netIndexOfUid                    = -1
	nativeEndian    binary.ByteOrder = binary.NativeEndian
	procNetDir                       = "/proc/net"
)

func ResolveSocketByProcSearch(network string, source, _ netip.AddrPort) int32 {
	if netIndexOfLocal < 0 || netIndexOfUid < 0 {
		return -1
	}

	var table string
	switch N.NetworkName(network) {
	case N.NetworkTCP:
		table = "tcp"
	case N.NetworkUDP:
		table = "udp"
	default:
		return -1
	}

	if source.Addr().Is6() {
		table += "6"
	}

	sIP := source.Addr().AsSlice()
	if len(sIP) == 0 {
		return -1
	}

	var portBytes [2]byte
	binary.BigEndian.PutUint16(portBytes[:], source.Port())
	local := fmt.Sprintf("%s:%s", hex.EncodeToString(nativeEndianIP(sIP)), hex.EncodeToString(portBytes[:]))

	file, err := os.Open(filepath.Join(procNetDir, table))
	if err != nil {
		return -1
	}
	defer file.Close()

	scanner := bufio.NewScanner(file)
	for scanner.Scan() {
		fields := strings.Fields(scanner.Text())

		if len(fields) <= netIndexOfLocal || len(fields) <= netIndexOfUid {
			continue
		}

		if strings.EqualFold(local, fields[netIndexOfLocal]) {
			uid, err := strconv.Atoi(fields[netIndexOfUid])
			if err != nil {
				return -1
			}

			return int32(uid)
		}
	}
	return -1
}

func nativeEndianIP(ip net.IP) []byte {
	if len(ip)%4 != 0 {
		return nil
	}
	result := make([]byte, len(ip))

	for i := 0; i < len(ip); i += 4 {
		value := binary.BigEndian.Uint32(ip[i:])

		nativeEndian.PutUint32(result[i:], value)
	}

	return result
}

func parseProcNetHeaderFile(path string) (int, int) {
	file, err := os.Open(path)
	if err != nil {
		return -1, -1
	}
	defer file.Close()

	return parseProcNetHeader(file)
}

func parseProcNetHeader(r io.Reader) (int, int) {
	scanner := bufio.NewScanner(r)
	if !scanner.Scan() {
		return -1, -1
	}

	columns := strings.Fields(scanner.Text())

	var txQueue, rxQueue, tr, tmWhen bool
	localIdx := -1
	uidIdx := -1

	for idx, col := range columns {
		offset := 0

		if txQueue && rxQueue {
			offset--
		}

		if tr && tmWhen {
			offset--
		}

		switch col {
		case "tx_queue":
			txQueue = true
		case "rx_queue":
			rxQueue = true
		case "tr":
			tr = true
		case "tm->when":
			tmWhen = true
		case "local_address":
			localIdx = idx + offset
		case "uid":
			uidIdx = idx + offset
		}
	}
	return localIdx, uidIdx
}

func init() {
	netIndexOfLocal, netIndexOfUid = parseProcNetHeaderFile(filepath.Join(procNetDir, "tcp"))
}
