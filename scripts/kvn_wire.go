package libv2ray

import (
    "errors"
    "sync"

    "github.com/amnezia-vpn/amneziawg-go/v3/conn"
    "github.com/amnezia-vpn/amneziawg-go/v3/device"
    "github.com/amnezia-vpn/amneziawg-go/v3/tun"
    "golang.org/x/sys/unix"
)

var wireLock sync.Mutex
var wireDevice *device.Device

// Android owns the original descriptor even when the engine fails.
func StartWire(fd int64, config string) error {
    wireLock.Lock()
    defer wireLock.Unlock()
    if wireDevice != nil { return errors.New("VPN already started") }
    copyFD, err := unix.Dup(int(fd))
    if err != nil { return errors.New("VPN descriptor unavailable") }
    iface, _, err := tun.CreateUnmonitoredTUNFromFD(copyFD)
    if err != nil { return errors.New("VPN interface unavailable") }
    d := device.NewDevice(iface, conn.NewDefaultBind(), device.NewLogger(device.LogLevelSilent, ""))
    if d.IpcSet(config) != nil || d.Up() != nil {
        d.Close()
        return errors.New("Invalid WireGuard or AmneziaWG configuration")
    }
    wireDevice = d
    return nil
}

func StopWire() {
    wireLock.Lock()
    defer wireLock.Unlock()
    if wireDevice != nil {
        wireDevice.Close()
        wireDevice = nil
    }
}
