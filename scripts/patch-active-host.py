import sys
from pathlib import Path

source = Path(sys.argv[1]) / "app/dispatcher/default.go"
code = source.read_text(encoding="utf-8")
marker = "\n\tob.Tag = handler.Tag()\n"
if code.count(marker) != 1:
    raise SystemExit("Xray dispatcher has changed")
code = code.replace('import (\n', 'import (\n\t"strings"\n', 1) if '"strings"' not in code else code
source.write_text(code.replace(marker, marker + """
	// Only record real app inbounds, excluding forced observatory probes.
	if isPickRoute != 1 && (inTag == "tun" || inTag == "proxy-http" || inTag == "proxy-socks") {
		tag := handler.Tag()
		if tag != "" && !strings.Contains(tag, ">>>") {
			if counter, err := d.stats.GetOrRegisterCounter("outbound>>>" + tag + ">>>traffic>>>kvnRoute"); err == nil && counter != nil {
				counter.Set(time.Now().UnixNano())
			}
		}
	}
"""), encoding="utf-8")
