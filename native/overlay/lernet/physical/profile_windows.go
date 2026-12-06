package physical

import (
	"runtime"
	"syscall"
	"unsafe"

	"github.com/go-ole/go-ole"
	"golang.org/x/sys/windows"
)

type networkProfile struct{ id, name string }

var (
	managerCLSID = ole.NewGUID("{DCB00C01-570F-4A9B-8D69-199FDBA5723B}")
	managerIID   = ole.NewGUID("{DCB00000-570F-4A9B-8D69-199FDBA5723B}")
)

// These methods are declared by the Windows SDK's netlistmgr.h. All four
// NLM interfaces derive from IDispatch, whose vtable occupies slots 0..6.
const (
	managerGetConnections  = 9
	enumeratorNext         = 8
	connectionGetNetwork   = 7
	connectionIsConnected  = 9
	connectionGetAdapterID = 12
	networkGetName         = 7
	networkGetID           = 11
)

func method(object *ole.IUnknown, slot int) uintptr {
	return *(*uintptr)(unsafe.Add(unsafe.Pointer(object.RawVTable), uintptr(slot)*unsafe.Sizeof(uintptr(0))))
}

func readCOM(object *ole.IUnknown, slot int, out unsafe.Pointer) bool {
	result, _, _ := syscall.SyscallN(method(object, slot), uintptr(unsafe.Pointer(object)), uintptr(out))
	return result == 0
}

func readConnectionProfile(connection *ole.IUnknown) (windows.GUID, networkProfile, bool) {
	var adapterID, networkID windows.GUID
	var connected int16
	statusKnown := readCOM(connection, connectionIsConnected, unsafe.Pointer(&connected))
	if statusKnown && connected == 0 {
		return windows.GUID{}, networkProfile{}, false
	}
	if !readCOM(connection, connectionGetAdapterID, unsafe.Pointer(&adapterID)) {
		return windows.GUID{}, networkProfile{}, true
	}
	if !statusKnown || adapterID == (windows.GUID{}) {
		return adapterID, networkProfile{}, true
	}
	var network *ole.IUnknown
	if !readCOM(connection, connectionGetNetwork, unsafe.Pointer(&network)) || network == nil {
		return adapterID, networkProfile{}, true
	}
	defer network.Release()
	if !readCOM(network, networkGetID, unsafe.Pointer(&networkID)) || networkID == (windows.GUID{}) {
		return adapterID, networkProfile{}, true
	}
	result := networkProfile{id: guidID(networkID)}
	var name *uint16
	if readCOM(network, networkGetName, unsafe.Pointer(&name)) && name != nil {
		result.name = ole.BstrToString(name)
		ole.SysFreeString((*int16)(unsafe.Pointer(name)))
	}
	return adapterID, result, true
}

func mergeProfile(profiles map[windows.GUID]networkProfile, id windows.GUID, profile networkProfile) {
	if previous, exists := profiles[id]; exists && previous.id != profile.id {
		profile = networkProfile{}
	}
	profiles[id] = profile
}

// Match NLM's actual connected network ID to its TCP/IP adapter GUID.
// Simultaneous, different profiles on the same adapter have no single identity.
func activeProfiles() map[windows.GUID]networkProfile {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	if err := ole.CoInitializeEx(0, ole.COINIT_MULTITHREADED); err != nil {
		if status, ok := err.(*ole.OleError); !ok || status.Code() != 1 {
			return nil
		}
	}
	defer ole.CoUninitialize()
	manager, err := ole.CreateInstance(managerCLSID, managerIID)
	if err != nil || manager == nil {
		return nil
	}
	defer manager.Release()
	var list *ole.IUnknown
	if !readCOM(manager, managerGetConnections, unsafe.Pointer(&list)) || list == nil {
		return nil
	}
	defer list.Release()
	result := make(map[windows.GUID]networkProfile)
	for {
		var fetched uint32
		var connection *ole.IUnknown
		hr, _, _ := syscall.SyscallN(method(list, enumeratorNext), uintptr(unsafe.Pointer(list)), 1, uintptr(unsafe.Pointer(&connection)), uintptr(unsafe.Pointer(&fetched)))
		if hr == 1 {
			return result
		} // S_FALSE, end of enumeration.
		if hr != 0 || fetched != 1 || connection == nil {
			return nil
		}
		id, profile, participates := readConnectionProfile(connection)
		connection.Release()
		if participates {
			// A possibly connected interface without an adapter ID cannot be
			// safely excluded from any adapter's set of active profiles.
			if id == (windows.GUID{}) {
				return nil
			}
			mergeProfile(result, id, profile)
		}
	}
}
