package libv2ray

func (x *CoreController) LastRouteAt(tag string) int64 {
	x.coreMutex.Lock()
	defer x.coreMutex.Unlock()
	if x.statsManager != nil {
		counter := x.statsManager.GetCounter("outbound>>>" + tag + ">>>traffic>>>kvnRoute")
		if counter != nil {
			return counter.Value()
		}
	}
	return 0
}
