# Anti-VPN module

`sentrix-module-antivpn-<version>.jar` checks the address of every player who joins and lets them in, flags them or
refuses them when the address belongs to a **Tor exit**, a **VPN or proxy network** or a **hosting / datacenter
network**.

## Requirements

- **Sentrix 0.1.4 or newer** (`/sentrix antivpn ...` goes through Sentrix 0.1.4).
- Paper 1.20.1 up to 26.3, one jar. Started on Paper 1.20.1, 1.21.11 and 26.3; the bot test (players joining from
  Tor, VPN, datacenter and normal addresses) runs on 1.21.11.
- The server must see the real player address. Behind a proxy such as mc-router, turn on the PROXY protocol on both
  sides (Paper: `proxies.proxy-protocol: true` in `config/paper-global.yml`). Otherwise every player has the proxy's
  private address and nobody is ever checked.

## Install

1. Put `sentrix-module-antivpn-<version>.jar` into `plugins/Sentrix/modules/` (not into `plugins/`).
2. Restart. The log shows `[Sentrix.antivpn] Anti-VPN active: tor=kick, vpn=flag, datacenter=flag; ...` and the lists
   are downloaded in the background.

Settings: `plugins/Sentrix/modules/antivpn/config.yml` (every key has a comment), texts in `messages.yml` there.
`/antivpn reload` applies changes without a restart.

## Privacy: local checks by default

Out of the box no player address leaves your server. The lists below are downloaded into the module folder (`lists/`)
and every check is a lookup in memory.

The third-party services proxycheck.io and ip-api.com are **off by default**. If you turn one on under `external:`,
the address of every joining player who is not on a list already is sent to that company. Only do that if your
players' privacy rules allow it. Note that ip-api.com's free endpoint is plain HTTP (not encrypted), 45 lookups per
minute and for non-commercial use only. Answers are cached per address (`cache-hours`, 24), each service has its own
per-minute limit, and a slow or failing service never blocks anyone: the player is let in.

Private, LAN, loopback, link-local and carrier-grade NAT addresses (`10.0.0.0/8`, `100.64.0.0/10`, `127.0.0.0/8`,
`172.16.0.0/12`, `192.168.0.0/16`, `fc00::/7`, `fe80::/10` and similar) are never checked, never sent anywhere and
never blocked.

## What happens per category

| Category | Default | Why |
|---|---|---|
| `tor` | `kick` | The Tor list is exact (every address on it is a Tor exit right now), and on Minecraft servers Tor is almost only used to dodge bans. |
| `vpn` | `flag` | VPN lists also catch normal players (school, work or privacy VPNs). |
| `datacenter` | `flag` | Some phone and home networks go through hosting companies. |

- `allow`: nothing happens (still logged).
- `flag`: the player joins normally. Staff with `sentrix.alerts` get an alert with **[Check]** and **[Allow]**
  buttons (saved as a Sentrix case), and the player gets suspicion points (Tor 3, VPN 2, datacenter 1; the Sentrix
  alert threshold is 10). At most one alert per player and category per hour (`flag.alert-cooldown-minutes`).
- `kick`: the player sees a general message that does not say how they were detected. No join or leave line is shown
  in chat. Staff get an INFO alert.

Players with `sentrix.antivpn.bypass` (default: ops) are never kicked or flagged. Players and addresses can also be
allowed in config.yml (`allow:`) or with `/antivpn allow`. `kick-before-join: true` refuses kick categories before the
player enters the world (then only the allow-list and `ops.json` get past it, since permissions are not known yet).
Player addresses only appear in staff alerts with `flag.show-ip-in-alerts: true` (off by default).

## Lists and their licences

| List | Category | Source | Refresh | Licence |
|---|---|---|---|---|
| `tor` | tor | [Tor Project exit list](https://check.torproject.org/torbulkexitlist) | 3 h | public data of the Tor Project |
| `x4bnet-vpn` | vpn | [X4BNet lists_vpn](https://github.com/X4BNet/lists_vpn) `output/vpn/ipv4.txt` + `ipv6.txt` | 24 h | MIT (X4BNet), built from IPLocate.io data: CC BY-SA 4.0, "IP address data powered by [IPLocate.io](https://www.iplocate.io)" |
| `x4bnet-datacenter` | datacenter | X4BNet lists_vpn `output/datacenter/ipv4.txt` + `ipv6.txt` | 24 h | same as above |
| `ip2asn` (off by default) | per AS number you list | [iptoasn.com](https://iptoasn.com) `ip2asn-combined.tsv.gz` (about 11 MB) | 7 days | public domain (PDDL) |

The lists are not inside the jar: each server downloads them itself from these addresses. A failed download keeps the
saved copy and is tried again after 30 minutes. With no network and no saved copy the list stays empty (nobody is
blocked) and the server starts normally. Your own ranges go into `lists.custom`, and more lists can be added under
`lists.sources`.

Lists are never complete: new or small VPN providers and home proxies are not on them. Treat a flag as a hint.

## Commands and permissions

`/antivpn ...` and `/sentrix antivpn ...` are the same command, with tab completion.

| Command | |
|---|---|
| `/antivpn check <player\|ip>` | what the address is, which list matched, the action, the player's last join decision |
| `/antivpn status` | lists (ranges, age, last download error), custom ranges, allow-list size, services, counters |
| `/antivpn allow <player\|uuid\|ip\|cidr>`, `allow remove <entry>`, `allow list` | edit `allowlist.yml` |
| `/antivpn reload` | re-read config.yml, messages.yml and allowlist.yml |
| `/antivpn refresh` | download every enabled list now |

| Permission | Default | |
|---|---|---|
| `sentrix.antivpn` | op | the command |
| `sentrix.antivpn.ip` | op | see addresses in `/antivpn check <player>` (the console always can) |
| `sentrix.antivpn.bypass` | op | never kicked or flagged (name set by `bypass-permission`) |

Every detection is written to the console and to `decisions.log` in the module folder (rotated at 5 MB, `log.file`).

## Build from source

Java 21. The Sentrix API comes from JitPack (`com.github.toprakeker:sentrix-api:v0.1.0`).

```
cd antivpn
./gradlew test build      # build/libs/sentrix-module-antivpn-<version>.jar
```

The jar is reproducible: building a release tag gives the same sha256 as the jar on that release.

## License

MIT, see [LICENSE](LICENSE). The downloaded lists keep their own licences (table above).
