package libv2ray

func (x *CoreController) LastRouteAt(tag string) int64 {
	x.mu.Lock()
	defer x.mu.Unlock()
	if x.stats != nil {
		counter := x.stats.GetCounter("outbound>>>" + tag + ">>>traffic>>>kvnRoute")
		if counter != nil {
			return counter.Value()
		}
	}
	return 0
}
