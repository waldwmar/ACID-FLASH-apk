package cz.acidflash.app.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import cz.acidflash.app.core.usb.AdbClient
import java.io.File

/**
 * Větve BUSYBOX a TERMUX – čisté jádro bez UI.
 *
 * BusyBox: katalog appletů, stav a spouštění lokálně (přes [Shell], root jen
 * když applet root opravdu potřebuje a `su` existuje) i na druhém telefonu
 * přes ADB ([AdbClient]), návod na instalaci a hotové automatizační skripty.
 *
 * Termux: katalog balíčků a příkazů, detekce aplikace a addonů, spouštění
 * příkazů přes oficiální RUN_COMMAND intent, automatizační skripty a české
 * návody. Příkazy se spouštějí jen na vlastním zařízení a v rozsahu, který
 * uživatel sám zadá – proto je katalog nástrojů vedený jako legální servisní
 * výbava (diagnostika vlastní sítě a služeb, zálohy, vývoj).
 *
 * Poznámka k oprávnění: pro RUN_COMMAND musí být v AndroidManifestu
 * deklarované `com.termux.permission.RUN_COMMAND` a uživatel ho aplikaci
 * povolí; v Termuxu navíc musí být `allow-external-apps=true`
 * v `~/.termux/termux.properties`. Když něco z toho chybí, [runInTermux]
 * vrátí návod místo pádu.
 */
object TermuxBusyBox {

    // =====================================================================
    // BUSYBOX
    // =====================================================================

    /**
     * Co nejúplnější seznam appletů BusyBoxu (sestavený podle upstream
     * konfigurace; konkrétní build jich může mít méně – skutečný počet
     * zjistí [busyBoxStatusLocal] přes `busybox --list`).
     */
    val BUSYBOX_APPLETS: List<String> = listOf(
        "[", "[[", "acpid", "add-shell", "addgroup", "adduser", "adjtimex",
        "ar", "arp", "arping", "ash", "awk", "base32", "base64", "basename",
        "bbconfig", "bc", "beep", "blkdiscard", "blkid", "blockdev",
        "bootchartd", "brctl", "bunzip2", "busybox", "bzcat", "bzip2", "cal",
        "cat", "chat", "chattr", "chgrp", "chmod", "chown", "chpasswd",
        "chroot", "chrt", "chvt", "cksum", "clear", "cmp", "comm", "conspy",
        "cp", "cpio", "crond", "crontab", "cryptpw", "cttyhack", "cut",
        "date", "dc", "dd", "deallocvt", "delgroup", "deluser", "depmod",
        "devmem", "df", "dhcprelay", "diff", "dirname", "dmesg", "dnsd",
        "dnsdomainname", "dos2unix", "dpkg", "dpkg-deb", "du", "dumpkmap",
        "dumpleases", "echo", "ed", "egrep", "eject", "env", "ether-wake",
        "expand", "expr", "factor", "fakeidentd", "fallocate", "false",
        "fatattr", "fbset", "fbsplash", "fdflush", "fdformat", "fdisk",
        "fgconsole", "fgrep", "find", "findfs", "flash_eraseall",
        "flash_lock", "flash_unlock", "flashcp", "flock", "fold", "free",
        "freeramdisk", "fsck", "fsck.minix", "fsfreeze", "fstrim", "fsync",
        "ftpd", "ftpget", "ftpput", "fuser", "getopt", "getty", "grep",
        "groups", "gunzip", "gzip", "halt", "hd", "hdparm", "head",
        "hexdump", "hexedit", "hostid", "hostname", "httpd", "hush",
        "hwclock", "i2cdetect", "i2cdump", "i2cget", "i2cset", "i2ctransfer",
        "id", "ifconfig", "ifdown", "ifenslave", "ifplugd", "ifup", "inetd",
        "init", "inotifyd", "insmod", "install", "ionice", "iostat", "ip",
        "ipaddr", "ipcalc", "ipcrm", "ipcs", "iplink", "iproute", "iprule",
        "iptunnel", "kbd_mode", "kill", "killall", "killall5", "klogd",
        "last", "less", "link", "linux32", "linux64", "linuxrc", "ln",
        "loadfont", "loadkmap", "logger", "login", "logname", "logread",
        "losetup", "lpd", "lpq", "lpr", "ls", "lsattr", "lsmod", "lsof",
        "lspci", "lsusb", "lzcat", "lzma", "lzop", "lzopcat", "makedevs",
        "makemime", "man", "md5sum", "mdev", "mesg", "microcom", "mkdir",
        "mkdosfs", "mke2fs", "mkfifo", "mkfs.ext2", "mkfs.minix",
        "mkfs.reiser", "mkfs.vfat", "mknod", "mkpasswd", "mkswap", "mktemp",
        "modinfo", "modprobe", "more", "mount", "mountpoint", "mpstat", "mt",
        "mv", "nameif", "nanddump", "nandwrite", "nbd-client", "nc",
        "netstat", "nice", "nl", "nmeter", "nohup", "nologin", "nproc",
        "nsenter", "nslookup", "ntpd", "od", "openvt", "partprobe", "passwd",
        "paste", "patch", "pgrep", "pidof", "ping", "ping6", "pipe_progress",
        "pivot_root", "pkill", "pmap", "popmaildir", "poweroff", "powertop",
        "printenv", "printf", "ps", "pscan", "pstree", "pwd", "pwdx",
        "raidautorun", "rdate", "rdev", "readlink", "readprofile",
        "realpath", "reboot", "reformime", "remove-shell", "renice", "reset",
        "resize", "resume", "rev", "rfkill", "rm", "rmdir", "rmmod", "route",
        "rpm", "rpm2cpio", "rtcwake", "run-init", "run-parts", "runlevel",
        "rx", "script", "scriptreplay", "sed", "seedrng", "sendmail", "seq",
        "setarch", "setconsole", "setfont", "setkeycodes", "setlogcons",
        "setpriv", "setserial", "setsid", "setuidgid", "sh", "sha1sum",
        "sha256sum", "sha3sum", "sha512sum", "showkey", "shred", "shuf",
        "slattach", "sleep", "smemcap", "sort", "split", "ssl_client",
        "start-stop-daemon", "stat", "strings", "stty", "su", "sulogin",
        "sum", "sv", "svc", "svlogd", "swapoff", "swapon", "switch_root",
        "sync", "sysctl", "syslogd", "tac", "tail", "tar", "taskset", "tc",
        "tcpsvd", "tee", "telnet", "telnetd", "test", "tftp", "tftpd",
        "time", "timeout", "top", "touch", "tr", "traceroute",
        "traceroute6", "true", "truncate", "ts", "tty", "ttysize", "tunctl",
        "tune2fs", "udhcpc", "udhcpc6", "udhcpd", "udpsvd", "uevent",
        "umount", "uname", "uncompress", "unexpand", "uniq", "unix2dos",
        "unlink", "unlzma", "unlzop", "unshare", "unxz", "unzip", "uptime",
        "usleep", "uudecode", "uuencode", "vconfig", "vi", "vlock",
        "volname", "wall", "watch", "watchdog", "wc", "wget", "which", "who",
        "whoami", "whois", "xargs", "xxd", "xz", "xzcat", "yes", "zcat",
        "zcip",
    )

    data class AppletInfo(val name: String, val description: String, val example: String)

    /** České popisy hlavních appletů; ostatní dostanou generický fallback. */
    private val appletDescriptions: Map<String, Pair<String, String>> = mapOf(
        "ash" to ("Malý POSIX shell BusyBoxu (výchozí sh na mnoha zařízeních)." to "busybox ash -c 'echo ahoj'"),
        "awk" to ("Zpracování textu po sloupcích a řádcích, malé skripty nad výpisy." to "busybox awk '{print \$1}' /proc/meminfo"),
        "base64" to ("Kódování a dekódování Base64." to "busybox base64 soubor.bin > soubor.b64"),
        "basename" to ("Odřízne cestu a nechá jen jméno souboru." to "busybox basename /system/bin/sh"),
        "blkid" to ("UUID a typ souborového systému oddílů (potřebuje root)." to "busybox blkid /dev/block/by-name/userdata"),
        "bunzip2" to ("Rozbalí .bz2 archiv." to "busybox bunzip2 zaloha.bz2"),
        "bzip2" to ("Komprese bzip2." to "busybox bzip2 -k zaloha.tar"),
        "cat" to ("Vypíše obsah souboru." to "busybox cat /proc/version"),
        "chmod" to ("Změní oprávnění souboru." to "busybox chmod 755 skript.sh"),
        "chown" to ("Změní vlastníka a skupinu souboru." to "busybox chown shell:shell /data/local/tmp/soubor"),
        "chroot" to ("Spustí příkaz v jiném kořenovém adresáři (root)." to "busybox chroot /data/linux /bin/sh"),
        "cksum" to ("Kontrolní součet CRC a velikost souboru." to "busybox cksum boot.img"),
        "clear" to ("Vyčistí terminál." to "busybox clear"),
        "cmp" to ("Porovná dva soubory bajt po bajtu." to "busybox cmp boot_a.img boot_b.img"),
        "cp" to ("Kopírování souborů a adresářů." to "busybox cp -a /sdcard/DCIM /sdcard/zaloha-dcim"),
        "cpio" to ("Archiv cpio – formát ramdisku v boot.img." to "busybox cpio -idmv < ramdisk.cpio"),
        "crond" to ("Plánovač úloh na pozadí (démon)." to "busybox crond -b -c /data/crontabs"),
        "crontab" to ("Editace a výpis plánovaných úloh." to "busybox crontab -l"),
        "cut" to ("Vyřízne sloupce nebo znaky z řádků." to "busybox cut -d: -f1 /etc/passwd"),
        "date" to ("Datum a čas, formátování i nastavení." to "busybox date '+%Y-%m-%d %H:%M:%S'"),
        "dd" to ("Nízkoúrovňové kopírování bloků – záloha oddílů (root, opatrně!)." to "busybox dd if=/dev/block/by-name/boot of=/sdcard/boot.img bs=4096"),
        "df" to ("Volné místo na připojených svazcích." to "busybox df -h"),
        "diff" to ("Rozdíl dvou textových souborů." to "busybox diff -u stary.txt novy.txt"),
        "dirname" to ("Odřízne jméno souboru a nechá cestu." to "busybox dirname /system/bin/sh"),
        "dmesg" to ("Log jádra (boot, ovladače, chyby)." to "busybox dmesg | busybox tail -n 50"),
        "dos2unix" to ("Převod konců řádků CRLF na LF." to "busybox dos2unix skript.sh"),
        "du" to ("Velikost adresářů a souborů." to "busybox du -sh /sdcard/*"),
        "echo" to ("Vypíše text." to "busybox echo ahoj"),
        "env" to ("Výpis a nastavení proměnných prostředí." to "busybox env"),
        "find" to ("Hledání souborů podle jména, velikosti, času…" to "busybox find /sdcard -name '*.apk' -size +10M"),
        "free" to ("Volná a použitá paměť RAM a swap." to "busybox free -m"),
        "grep" to ("Hledání textu podle vzoru v souborech i výstupu." to "busybox grep -r 'ro.build' /system/build.prop"),
        "gunzip" to ("Rozbalí .gz archiv." to "busybox gunzip zaloha.gz"),
        "gzip" to ("Komprese gzip." to "busybox gzip -k zaloha.tar"),
        "head" to ("První řádky souboru." to "busybox head -n 20 /proc/cpuinfo"),
        "hexdump" to ("Hexadecimální výpis souboru." to "busybox hexdump -C boot.img | busybox head"),
        "hostname" to ("Jméno zařízení v síti." to "busybox hostname"),
        "httpd" to ("Malý webový server (jen vlastní síť, bez šifrování)." to "busybox httpd -p 8080 -h /sdcard/www"),
        "id" to ("UID, GID a skupiny aktuálního uživatele." to "busybox id"),
        "ifconfig" to ("Síťová rozhraní a IP adresy (starší nástroj)." to "busybox ifconfig wlan0"),
        "insmod" to ("Zavede modul jádra (root, musí sedět verze jádra)." to "busybox insmod modul.ko"),
        "ip" to ("Moderní správa sítě: adresy, routy, linky." to "busybox ip addr show"),
        "kill" to ("Pošle signál procesu podle PID." to "busybox kill -9 1234"),
        "killall" to ("Ukončí procesy podle jména." to "busybox killall -9 zaseknuta_aplikace"),
        "less" to ("Stránkovaný prohlížeč textu." to "busybox less /proc/cpuinfo"),
        "ln" to ("Vytváří tvrdé a symbolické odkazy." to "busybox ln -s /data/adb/magisk/busybox /data/local/tmp/busybox"),
        "losetup" to ("Připojí soubor jako loop zařízení (root)." to "busybox losetup -f --show system.img"),
        "ls" to ("Výpis adresáře." to "busybox ls -la /data/local/tmp"),
        "lsmod" to ("Zavedené moduly jádra." to "busybox lsmod"),
        "lsof" to ("Otevřené soubory a síťová spojení procesů." to "busybox lsof -i"),
        "md5sum" to ("MD5 otisk souboru (kontrola stažení)." to "busybox md5sum rom.zip"),
        "mkdir" to ("Vytvoří adresář." to "busybox mkdir -p /sdcard/zaloha/dnes"),
        "mkswap" to ("Připraví swap na oddílu/souboru (root)." to "busybox mkswap /data/swapfile"),
        "modprobe" to ("Zavede modul jádra včetně závislostí (root)." to "busybox modprobe wireguard"),
        "more" to ("Jednoduchý stránkovaný prohlížeč." to "busybox more /proc/meminfo"),
        "mount" to ("Připojí souborový systém / výpis připojení (root pro zápis)." to "busybox mount -o remount,rw /system"),
        "mv" to ("Přesun a přejmenování." to "busybox mv stary.txt novy.txt"),
        "nc" to ("Netcat – TCP/UDP spojení, test portů vlastní sítě." to "busybox nc -vz 192.168.1.1 80"),
        "netstat" to ("Síťová spojení a naslouchající porty." to "busybox netstat -tulpn"),
        "nohup" to ("Spustí příkaz tak, aby přežil odhlášení." to "busybox nohup skript.sh > log.txt 2>&1 &"),
        "nslookup" to ("Dotaz na DNS server." to "busybox nslookup example.com"),
        "od" to ("Výpis souboru v oktalové/hex podobě." to "busybox od -An -tx1 boot.img | busybox head"),
        "patch" to ("Aplikuje diff patch na zdrojáky." to "busybox patch -p1 < oprava.patch"),
        "pgrep" to ("Najde PID procesů podle jména/vzoru." to "busybox pgrep -fl termux"),
        "pidof" to ("PID procesu podle jména." to "busybox pidof com.termux"),
        "ping" to ("Test dostupnosti hostitele (ICMP)." to "busybox ping -c 4 192.168.1.1"),
        "pkill" to ("Ukončí procesy podle vzoru jména." to "busybox pkill -f zaseknuty_skript"),
        "printf" to ("Formátovaný výpis jako v C." to "busybox printf '%s %d\\n' verze 3"),
        "ps" to ("Běžící procesy." to "busybox ps -ef"),
        "pwd" to ("Aktuální adresář." to "busybox pwd"),
        "readlink" to ("Kam ukazuje symbolický odkaz." to "busybox readlink -f /system/bin/sh"),
        "realpath" to ("Absolutní kanonická cesta." to "busybox realpath ../soubor.txt"),
        "reboot" to ("Restart zařízení (root; radši přes systémové reboot)." to "busybox reboot"),
        "renice" to ("Změní prioritu běžícího procesu." to "busybox renice 10 -p 1234"),
        "rm" to ("Mazání souborů a adresářů (nevratné!)." to "busybox rm -rf /sdcard/docasne"),
        "rmdir" to ("Smaže prázdný adresář." to "busybox rmdir /sdcard/prazdny"),
        "route" to ("Routovací tabulka (starší nástroj)." to "busybox route -n"),
        "sed" to ("Proudový editor textu – nahrazování a úpravy." to "busybox sed -i 's/stary/novy/g' soubor.txt"),
        "seq" to ("Posloupnost čísel." to "busybox seq 1 10"),
        "sh" to ("Shell BusyBoxu (ash)." to "busybox sh skript.sh"),
        "sha1sum" to ("SHA-1 otisk souboru." to "busybox sha1sum rom.zip"),
        "sha256sum" to ("SHA-256 otisk – ověření stažených souborů." to "busybox sha256sum rom.zip"),
        "shred" to ("Bezpečné přepsání souboru před smazáním." to "busybox shred -u citlivy.txt"),
        "sleep" to ("Počká zadaný čas." to "busybox sleep 5"),
        "sort" to ("Řazení řádků." to "busybox sort -n velikosti.txt"),
        "split" to ("Rozdělí soubor na části." to "busybox split -b 100M velky.zip cast-"),
        "stat" to ("Detailní informace o souboru." to "busybox stat /system/bin/sh"),
        "strings" to ("Čitelné řetězce z binárního souboru." to "busybox strings boot.img | busybox grep -i android"),
        "su" to ("Přepnutí na jiného uživatele (na Androidu řeší Magisk/KernelSU)." to "busybox su -c id"),
        "sync" to ("Zapíše buffery na disk." to "busybox sync"),
        "sysctl" to ("Parametry jádra za běhu (čtení i zápis s rootem)." to "busybox sysctl net.ipv4.ip_forward"),
        "tac" to ("Vypíše soubor od konce po řádcích." to "busybox tac log.txt"),
        "tail" to ("Poslední řádky souboru, -f sleduje živě." to "busybox tail -f /sdcard/log.txt"),
        "tar" to ("Archiv tar – zálohy a balení adresářů." to "busybox tar -czf zaloha.tar.gz /sdcard/Dokumenty"),
        "tee" to ("Kopíruje vstup na obrazovku i do souboru." to "busybox dmesg | busybox tee /sdcard/dmesg.txt"),
        "test" to ("Podmínky v shell skriptech ([ … ])." to "busybox test -f /sdcard/soubor && echo existuje"),
        "timeout" to ("Spustí příkaz s časovým limitem." to "busybox timeout 10 busybox ping 192.168.1.1"),
        "top" to ("Živý přehled procesů a zátěže." to "busybox top -n 1"),
        "touch" to ("Vytvoří prázdný soubor / obnoví čas." to "busybox touch /sdcard/znacka.txt"),
        "tr" to ("Překlad a mazání znaků." to "busybox tr 'a-z' 'A-Z' < maly.txt"),
        "traceroute" to ("Cesta paketů k hostiteli." to "busybox traceroute 8.8.8.8"),
        "truncate" to ("Zmenší/zvětší soubor na danou velikost." to "busybox truncate -s 100M disk.img"),
        "uname" to ("Informace o jádru a architektuře." to "busybox uname -a"),
        "uniq" to ("Odstraní duplicitní sousední řádky." to "busybox sort seznam.txt | busybox uniq -c"),
        "unzip" to ("Rozbalí ZIP archiv." to "busybox unzip rom.zip -d /sdcard/rom"),
        "uptime" to ("Jak dlouho běží systém a zátěž." to "busybox uptime"),
        "vi" to ("Textový editor vi." to "busybox vi /data/local/tmp/poznamky.txt"),
        "watch" to ("Opakovaně spouští příkaz a ukazuje výstup." to "busybox watch -n 2 busybox free -m"),
        "wc" to ("Počet řádků, slov a bajtů." to "busybox wc -l log.txt"),
        "wget" to ("Stahování souborů přes HTTP/HTTPS/FTP." to "busybox wget https://example.com/soubor.zip"),
        "which" to ("Cesta k příkazu v PATH." to "busybox which sh"),
        "whoami" to ("Jméno aktuálního uživatele." to "busybox whoami"),
        "xargs" to ("Skládá příkaz z položek na vstupu." to "busybox find /sdcard -name '*.tmp' | busybox xargs rm -f"),
        "xxd" to ("Hex výpis a zpětný převod." to "busybox xxd boot.img | busybox head"),
        "xz" to ("Komprese xz." to "busybox xz -k zaloha.tar"),
        "yes" to ("Opakovaně vypisuje text (potvrzování dotazů)." to "busybox yes | prikaz"),
        "zcat" to ("Vypíše obsah .gz bez rozbalení." to "busybox zcat log.gz | busybox grep chyba"),
    )

    /** Popis appletu; neznámý/mimo katalog dostane generický fallback. */
    fun appletInfo(name: String): AppletInfo {
        val key = name.trim().lowercase()
        val known = appletDescriptions[key]
        return when {
            known != null -> AppletInfo(key, known.first, known.second)
            key in BUSYBOX_APPLETS -> AppletInfo(
                key,
                "Applet BusyBoxu „$key“. Podrobnou nápovědu ukáže „busybox $key --help“.",
                "busybox $key --help",
            )
            else -> AppletInfo(
                key.ifBlank { name },
                "„$name“ není v katalogu appletů BusyBoxu. Seznam appletů v konkrétním " +
                    "buildu ukáže „busybox --list“.",
                "busybox --list",
            )
        }
    }

    /** Známé cesty, kde se busybox na Androidu obvykle nachází. */
    private val busyBoxPaths = listOf(
        "/data/adb/magisk/busybox",
        "/system/xbin/busybox",
        "/system/bin/busybox",
        "/data/data/com.termux/files/usr/bin/busybox",
        "/data/local/tmp/busybox",
        "/sbin/busybox",
    )

    /** Applety, které bez rootu typicky nic neudělají. */
    private val rootApplets = setOf(
        "blkid", "blockdev", "chroot", "devmem", "fdisk", "flash_eraseall",
        "flashcp", "halt", "hwclock", "insmod", "losetup", "mdev", "mkswap",
        "modprobe", "mount", "pivot_root", "poweroff", "reboot", "rmmod",
        "route", "setpriv", "swapoff", "swapon", "switch_root", "sysctl",
        "umount", "brctl", "ifconfig", "ip", "tc", "tunctl", "vconfig",
    )

    private fun validApplet(applet: String): String? =
        applet.trim().lowercase().takeIf { it in BUSYBOX_APPLETS }

    private fun rootLikely(): Boolean =
        listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/data/adb/magisk/magisk")
            .any { File(it).exists() }

    /** Příkaz pro zjištění stavu – jeden shell běh, výstup po řádcích. */
    private fun busyBoxStatusCommand(): String =
        "command -v busybox 2>/dev/null; " +
            "busybox 2>&1 | head -n 1; " +
            "busybox --list 2>/dev/null | wc -l; " +
            "ls -l " + busyBoxPaths.joinToString(" ") + " 2>/dev/null"

    private fun formatBusyBoxStatus(raw: String, where: String): String {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val path = lines.firstOrNull { it.startsWith("/") && !it.startsWith("-") }
        val version = lines.firstOrNull { it.contains("BusyBox v", ignoreCase = true) }
        val count = lines.firstNotNullOfOrNull { it.toIntOrNull() }
        val found = lines.filter { it.contains("busybox") && it.startsWith("-") }
        if (path == null && version == null && found.isEmpty()) {
            return "BusyBox $where nenalezen (není v PATH ani na známých cestách).\n" +
                "Nainstaluj ho podle návodu: Magisk modul „BusyBox for Android NDK“, " +
                "v Termuxu „pkg install busybox“, nebo ruční binárka do /data/local/tmp."
        }
        return buildString {
            appendLine("BusyBox $where: nalezen")
            if (path != null) appendLine("Cesta (which): $path")
            if (version != null) appendLine("Verze: $version")
            if (count != null && count > 0) appendLine("Počet appletů (busybox --list): $count")
            if (found.isNotEmpty()) {
                appendLine("Známé cesty:")
                found.forEach { appendLine("  $it") }
            }
        }.trim()
    }

    /** Stav BusyBoxu na tomto telefonu: which, verze, cesta, počet appletů. */
    fun busyBoxStatusLocal(): String {
        val result = Shell.run(busyBoxStatusCommand())
        return formatBusyBoxStatus(result.output, "na tomto telefonu")
    }

    /** Stav BusyBoxu na druhém telefonu přes ADB. */
    fun busyBoxStatusRemote(client: AdbClient): String = try {
        formatBusyBoxStatus(client.shell(busyBoxStatusCommand()), "na druhém telefonu")
    } catch (e: Exception) {
        "Stav BusyBoxu na druhém telefonu se nepodařilo zjistit: ${e.message}\n" +
            "Zkontroluj připojení (USB OTG / bezdrátové ADB) a potvrzení ladění na cílovém zařízení."
    }

    /**
     * Spustí applet lokálně. Applet se validuje proti katalogu, argumenty
     * zadává uživatel (expertní funkce). Root se použije jen pro applety,
     * které ho potřebují, a jen když `su` existuje – jinak běží běžný shell
     * a výstup případně vysvětlí chybějící oprávnění.
     */
    fun runBusyBoxLocal(applet: String, args: String): String {
        val valid = validApplet(applet)
            ?: return "Neznámý applet „$applet“. Vyber applet z katalogu " +
                "(${BUSYBOX_APPLETS.size} položek), nebo ověř „busybox --list“."
        val command = "busybox '$valid'" + if (args.isBlank()) "" else " $args"
        val needsRoot = valid in rootApplets
        val result = if (needsRoot && rootLikely()) {
            Shell.run(command, root = true)
        } else {
            Shell.run(command)
        }
        val hint = if (needsRoot && !rootLikely()) {
            "\nPoznámka: applet „$valid“ obvykle vyžaduje root a na zařízení nebyl nalezen su."
        } else {
            ""
        }
        return (result.output.ifBlank { "(bez výstupu, kód ${result.code})" }) + hint
    }

    /** Spustí applet na druhém telefonu přes ADB shell. */
    fun runBusyBoxRemote(client: AdbClient, applet: String, args: String): String {
        val valid = validApplet(applet)
            ?: return "Neznámý applet „$applet“. Vyber applet z katalogu " +
                "(${BUSYBOX_APPLETS.size} položek), nebo ověř „busybox --list“."
        val command = "busybox '$valid'" + if (args.isBlank()) "" else " $args"
        return try {
            client.shell("$command; echo [exit:\$?]")
                .ifBlank { "(bez výstupu)" }
        } catch (e: Exception) {
            "Příkaz na druhém telefonu selhal: ${e.message}\n" +
                "Zkontroluj připojení ADB a jestli je na cílovém zařízení BusyBox nainstalovaný."
        }
    }

    /** Český návod na instalaci BusyBoxu všemi běžnými cestami. */
    fun busyBoxInstallGuide(): String = """
        INSTALACE BUSYBOXU – MOŽNOSTI

        1) Magisk modul „BusyBox for Android NDK“ (doporučeno s rootem)
           - V Magisku: Moduly → Instalovat ze souboru, nebo z repozitáře modulů.
           - Modul nainstaluje busybox do /data/adb/magisk/busybox a vytvoří
             symlinky appletů, takže fungují i holé příkazy (ls, grep, tar…).
           - Po instalaci restartuj telefon a ověř: busybox --list | wc -l
           - KernelSU/APatch: modul se instaluje stejně přes jejich správce modulů.

        2) Termux (bez rootu)
           - V Termuxu: pkg update && pkg install -y busybox
           - Binárka bude v /data/data/com.termux/files/usr/bin/busybox a je
             dostupná jen uvnitř Termuxu (jiné aplikace na ni nedosáhnou).

        3) Ruční binárka (bez rootu, dočasně)
           - Stáhni statickou binárku pro svou architekturu (arm64-v8a apod.)
             jen z důvěryhodného zdroje a ověř její SHA-256.
           - Nahraj ji do /data/local/tmp (přes ADB nebo správce souborů),
             nastav oprávnění: chmod 755 /data/local/tmp/busybox
           - Spouštěj plnou cestou: /data/local/tmp/busybox ls -la
           - Po restartu může /data/local/tmp zůstat, ale nic to nezaručuje.

        4) Symlinky appletů (s rootem)
           - busybox --install -s /system/xbin   (vytvoří symlink pro každý applet)
           - Na moderním Androidu je /system jen pro čtení – proto je lepší
             Magisk modul, který symlinky drží přes overlay bez zásahu do systému.

        VAROVÁNÍ
        - BusyBox s rootem umí smazat nebo přepsat cokoli (dd, rm -rf, mount).
          Před zápisem do oddílů si vždy zálohuj a dvakrát zkontroluj cíl.
        - Binárky z neznámých zdrojů mohou obsahovat škodlivý kód; preferuj
          Magisk modul / Termux balíček a ověřuj hashe.
        - Některé ROM BusyBox obsahují, jiné záměrně ne – stav ověříš tlačítkem
          stavu (which busybox, verze, busybox --list).
        - Applety se liší podle buildu; katalog v aplikaci je maximální seznam,
          skutečnost ukáže „busybox --list“ na konkrétním zařízení.
    """.trimIndent()

    /** Hotové BusyBox skripty (název → skript). */
    fun busyBoxAutomation(): List<Pair<String, String>> = listOf(
        "Záloha složky do tar.gz s datem" to """
            #!/system/bin/sh
            # Záloha vybrané složky na interní úložiště.
            SRC=/sdcard/Dokumenty
            DST=/sdcard/zaloha-busybox
            busybox mkdir -p "${'$'}DST"
            busybox tar -czf "${'$'}DST/dokumenty-${'$'}(busybox date +%Y%m%d-%H%M).tar.gz" -C /sdcard Dokumenty
            busybox ls -lh "${'$'}DST"
        """.trimIndent(),
        "Čištění dočasných souborů" to """
            #!/system/bin/sh
            # Smaže jen bezpečné dočasné soubory starší 7 dnů. Nejdřív výpis, pak mazání.
            busybox find /sdcard -maxdepth 3 -name '*.tmp' -mtime +7 -print
            busybox find /data/local/tmp -type f -mtime +7 -delete
            busybox df -h /data /sdcard
        """.trimIndent(),
        "Síťová diagnostika" to """
            #!/system/bin/sh
            # Přehled sítě vlastního zařízení.
            busybox ip addr show
            busybox ip route
            busybox ping -c 4 192.168.1.1
            busybox nslookup example.com
            busybox netstat -tulpn
        """.trimIndent(),
        "Sledování logu s filtrem" to """
            #!/system/bin/sh
            # Živé sledování logu, jen řádky s chybou. Ukončí Ctrl+C.
            busybox tail -f /sdcard/log.txt | busybox grep -i -E 'chyba|error|fail'
        """.trimIndent(),
        "Hash souborů (SHA-256)" to """
            #!/system/bin/sh
            # Otisky všech souborů ve složce – kontrola stažených ROM a záloh.
            cd /sdcard/Download || exit 1
            busybox sha256sum * > SHA256SUMS.txt
            busybox cat SHA256SUMS.txt
        """.trimIndent(),
        "Přehled místa a největších složek" to """
            #!/system/bin/sh
            busybox df -h
            busybox du -sh /sdcard/* 2>/dev/null | busybox sort -h | busybox tail -n 15
            busybox free -m
            busybox uptime
        """.trimIndent(),
        "Kontrola procesů a zátěže" to """
            #!/system/bin/sh
            busybox top -n 1 | busybox head -n 20
            busybox ps -ef | busybox grep -v grep | busybox head -n 30
        """.trimIndent(),
    )

    // =====================================================================
    // TERMUX
    // =====================================================================

    data class TermuxPackage(
        val name: String,
        val category: String,
        val description: String,
        val installCommand: String,
    )

    private fun pkg(name: String, category: String, description: String) =
        TermuxPackage(name, category, description, "pkg install -y $name")

    /**
     * Katalog balíčků Termuxu (80+). Nástroje jsou legální servisní a
     * vývojová výbava; síťové a bezpečnostní balíčky slouží k diagnostice
     * a auditu vlastních zařízení a sítí.
     */
    fun termuxPackages(): List<TermuxPackage> = listOf(
        // --- Základ ---
        pkg("bash", "Základ", "Shell Bash (výchozí shell Termuxu)."),
        pkg("zsh", "Základ", "Shell Zsh s doplňováním a tématy (oh-my-zsh)."),
        pkg("fish", "Základ", "Přátelský shell s nápovědou při psaní."),
        pkg("coreutils", "Základ", "Základní GNU nástroje: ls, cp, mv, cat, chmod…"),
        pkg("curl", "Základ", "Stahování a HTTP požadavky z příkazové řádky."),
        pkg("wget", "Základ", "Stahování souborů a zrcadlení webů."),
        pkg("nano", "Základ", "Jednoduchý textový editor."),
        pkg("vim", "Základ", "Editor Vim."),
        pkg("neovim", "Základ", "Editor Neovim s pluginy a LSP."),
        pkg("tmux", "Základ", "Terminálový multiplexer – více relací v jednom okně."),
        pkg("screen", "Základ", "Starší terminálový multiplexer."),
        pkg("htop", "Základ", "Interaktivní přehled procesů a zátěže."),
        pkg("tree", "Základ", "Stromový výpis adresářů."),
        pkg("file", "Základ", "Rozpozná typ souboru podle obsahu."),
        pkg("zip", "Základ", "Tvorba ZIP archivů."),
        pkg("unzip", "Základ", "Rozbalování ZIP archivů."),
        pkg("p7zip", "Základ", "7-Zip: 7z, zip, rar a další formáty."),
        pkg("tar", "Základ", "Archivy tar (zálohy domovského adresáře)."),
        pkg("rsync", "Základ", "Synchronizace a zálohování souborů lokálně i přes SSH."),
        pkg("mc", "Základ", "Midnight Commander – dvoupanelový správce souborů."),
        pkg("man", "Základ", "Manuálové stránky příkazů."),
        pkg("less", "Základ", "Stránkovaný prohlížeč textu."),
        pkg("grep", "Základ", "GNU grep – hledání v textu."),
        pkg("sed", "Základ", "GNU sed – proudové úpravy textu."),
        pkg("gawk", "Základ", "GNU awk – zpracování sloupcových dat."),
        pkg("findutils", "Základ", "GNU find a xargs."),
        pkg("diffutils", "Základ", "diff, cmp a porovnávání souborů."),
        pkg("procps", "Základ", "ps, top, free, vmstat."),
        pkg("util-linux", "Základ", "lsblk, mount, dmesg a další systémové nástroje."),
        pkg("termux-api", "Základ", "Příkazy pro Android API (baterie, kamera, SMS…); vyžaduje i addon aplikaci Termux:API."),
        pkg("termux-exec", "Základ", "Oprava shebangů a spouštění skriptů v Termuxu."),
        pkg("termux-am", "Základ", "Rychlé volání Android activity manageru (am) z Termuxu."),
        // --- Vývoj ---
        pkg("git", "Vývoj", "Verzování kódu Git."),
        pkg("gh", "Vývoj", "GitHub CLI – repozitáře, PR a issues z terminálu."),
        pkg("clang", "Vývoj", "Překladač C/C++ (LLVM)."),
        pkg("make", "Vývoj", "GNU Make – build systém."),
        pkg("cmake", "Vývoj", "CMake – generátor buildů."),
        pkg("ninja", "Vývoj", "Rychlý build nástroj Ninja."),
        pkg("pkg-config", "Vývoj", "Zjišťování cest a voleb knihoven při buildu."),
        pkg("binutils", "Vývoj", "Linker, objdump, readelf, strip."),
        pkg("gdb", "Vývoj", "Debugger GNU GDB."),
        pkg("strace", "Vývoj", "Sledování systémových volání procesu."),
        pkg("autoconf", "Vývoj", "Generování configure skriptů."),
        pkg("automake", "Vývoj", "Generování Makefile z Makefile.am."),
        pkg("libtool", "Vývoj", "Přenositelné linkování knihoven."),
        pkg("jq", "Vývoj", "Zpracování JSON v příkazové řádce."),
        pkg("ripgrep", "Vývoj", "Extrémně rychlé hledání v kódu (rg)."),
        pkg("fd", "Vývoj", "Rychlé hledání souborů (fd)."),
        pkg("fzf", "Vývoj", "Fuzzy vyhledávač pro soubory a historii."),
        pkg("bat", "Vývoj", "cat se zvýrazněním syntaxe."),
        pkg("shellcheck", "Vývoj", "Kontrola shell skriptů na chyby."),
        pkg("android-tools", "Vývoj", "adb a fastboot pro ovládání jiného telefonu přes USB OTG/síť."),
        pkg("proot", "Vývoj", "Uživatelský chroot bez rootu (základ proot-distro)."),
        pkg("proot-distro", "Vývoj", "Instalace Linux distribucí (Debian, Ubuntu, Arch…) bez rootu."),
        pkg("patchelf", "Vývoj", "Úprava ELF binárek (rpath, interpreter)."),
        pkg("qemu-utils", "Vývoj", "Nástroje QEMU pro diskové obrazy (qemu-img)."),
        // --- Jazyky ---
        pkg("python", "Jazyky", "Python 3 včetně pip."),
        pkg("nodejs", "Jazyky", "Node.js a npm."),
        pkg("nodejs-lts", "Jazyky", "Node.js LTS verze."),
        pkg("golang", "Jazyky", "Programovací jazyk Go."),
        pkg("rust", "Jazyky", "Rust včetně cargo."),
        pkg("php", "Jazyky", "PHP (CLI i vestavěný server)."),
        pkg("ruby", "Jazyky", "Ruby a gem."),
        pkg("openjdk-17", "Jazyky", "Java 17 (OpenJDK) – javac a java."),
        pkg("openjdk-21", "Jazyky", "Java 21 (OpenJDK)."),
        pkg("perl", "Jazyky", "Perl."),
        pkg("lua54", "Jazyky", "Lua 5.4."),
        pkg("kotlin", "Jazyky", "Kotlin překladač (kotlinc)."),
        // --- Síť ---
        pkg("openssh", "Síť", "SSH klient i server (sshd na portu 8022)."),
        pkg("nmap", "Síť", "Mapování a diagnostika vlastní sítě a služeb."),
        pkg("netcat-openbsd", "Síť", "Netcat – test TCP/UDP spojení a portů."),
        pkg("iproute2", "Síť", "ip addr/route/link – správa sítě."),
        pkg("iputils", "Síť", "ping a další ICMP nástroje."),
        pkg("dnsutils", "Síť", "dig a nslookup – dotazy na DNS."),
        pkg("whois", "Síť", "Informace o doménách a IP rozsazích."),
        pkg("traceroute", "Síť", "Sledování cesty paketů."),
        pkg("mtr", "Síť", "Kombinace ping + traceroute v reálném čase."),
        pkg("iperf3", "Síť", "Měření propustnosti sítě mezi vlastními zařízeními."),
        pkg("socat", "Síť", "Univerzální přesměrování socketů a portů."),
        pkg("aria2", "Síť", "Rychlý stahovač (HTTP, FTP, BitTorrent) s více vlákny."),
        pkg("lftp", "Síť", "FTP/SFTP klient s frontou a zrcadlením."),
        pkg("tor", "Síť", "Tor klient pro anonymní připojení."),
        pkg("proxychains-ng", "Síť", "Směrování aplikací přes proxy (SOCKS/HTTP)."),
        pkg("wireguard-tools", "Síť", "Nástroje WireGuard VPN (wg, wg-quick)."),
        // --- Bezpečnost ---
        pkg("openssl", "Bezpečnost", "Šifrování, certifikáty a TLS testy (openssl s_client)."),
        pkg("gnupg", "Bezpečnost", "GPG šifrování a podpisy souborů a zpráv."),
        pkg("age", "Bezpečnost", "Moderní jednoduché šifrování souborů."),
        pkg("pass", "Bezpečnost", "Správce hesel v GPG šifrovaných souborech."),
        pkg("clamav", "Bezpečnost", "Antivirový skener souborů."),
        pkg("hydra", "Bezpečnost", "Audit síly hesel vlastních služeb (jen na systémech, které vlastníš nebo máš povoleno testovat)."),
        pkg("john", "Bezpečnost", "Kontrola síly hesel vlastních účtů (offline audit)."),
        // --- Média ---
        pkg("ffmpeg", "Média", "Převod a úprava videa a zvuku."),
        pkg("imagemagick", "Média", "Úprava obrázků z příkazové řádky (convert, identify)."),
        pkg("yt-dlp", "Média", "Stahování vlastního/legálního obsahu z video služeb."),
        pkg("mpv", "Média", "Přehrávač videa a zvuku (i bez GUI přes termux-x11)."),
        pkg("sox", "Média", "Zpracování zvuku (efekty, převody)."),
        pkg("flac", "Média", "Bezztrátový zvukový formát FLAC."),
        pkg("lame", "Média", "MP3 enkodér."),
        pkg("exiftool", "Média", "Čtení a úprava metadat fotek a médií (EXIF)."),
        pkg("tesseract", "Média", "OCR – rozpoznávání textu z obrázků."),
        pkg("poppler", "Média", "Nástroje pro PDF (pdftotext, pdfinfo)."),
        pkg("ghostscript", "Média", "Zpracování PDF a PostScriptu."),
        // --- Databáze ---
        pkg("sqlite", "Databáze", "SQLite databáze a CLI (i databáze aplikací)."),
        pkg("mariadb", "Databáze", "MariaDB server a klient (MySQL kompatibilní)."),
        pkg("postgresql", "Databáze", "PostgreSQL server a psql klient."),
        pkg("redis", "Databáze", "Redis server a redis-cli."),
        // --- Text ---
        pkg("pandoc", "Text", "Převody dokumentů (Markdown, HTML, PDF, DOCX…)."),
        pkg("groff", "Text", "Sazba textu a manuálových stránek."),
        pkg("w3m", "Text", "Textový webový prohlížeč."),
        pkg("lynx", "Text", "Textový webový prohlížeč Lynx."),
        pkg("translate-shell", "Text", "Překladač v terminálu (trans)."),
        pkg("aspell", "Text", "Kontrola pravopisu."),
        pkg("dos2unix", "Text", "Převod konců řádků Windows ↔ Unix."),
        pkg("xmlstarlet", "Text", "Zpracování XML z příkazové řádky."),
        // --- Systém ---
        pkg("busybox", "Systém", "BusyBox applety uvnitř Termuxu (bez rootu)."),
        pkg("tsu", "Systém", "sudo pro Termux přes root (vyžaduje root-repo a root zařízení)."),
        pkg("root-repo", "Systém", "Repozitář balíčků vyžadujících root (tsu aj.)."),
        pkg("x11-repo", "Systém", "Repozitář X11 balíčků (grafické aplikace, termux-x11)."),
        pkg("cronie", "Systém", "Plánovač cron (crond, crontab)."),
        pkg("at", "Systém", "Jednorázové naplánování příkazu (at, atq)."),
        pkg("termux-services", "Systém", "Správa služeb na pozadí (sv up/down, sshd, crond)."),
        pkg("neofetch", "Systém", "Přehled systému s logem v terminálu."),
        pkg("fastfetch", "Systém", "Rychlý přehled systému (nástupce neofetch)."),
        pkg("termux-elf-cleaner", "Systém", "Čištění ELF souborů pro Android linker."),
        // --- Addony (aplikace z F-Droid/GitHub, stejný zdroj jako Termux) ---
        TermuxPackage(
            "termux-boot", "Addony",
            "Addon aplikace Termux:Boot – skripty z ~/.termux/boot po startu telefonu.",
            "Nainstaluj addon Termux:Boot z F-Droidu/GitHubu (stejný zdroj jako Termux)",
        ),
        TermuxPackage(
            "termux-widget", "Addony",
            "Addon Termux:Widget – zkratky skriptů z ~/.shortcuts na ploše.",
            "Nainstaluj addon Termux:Widget z F-Droidu/GitHubu (stejný zdroj jako Termux)",
        ),
        TermuxPackage(
            "termux-styling", "Addony",
            "Addon Termux:Styling – barvy a písma terminálu.",
            "Nainstaluj addon Termux:Styling z F-Droidu/GitHubu (stejný zdroj jako Termux)",
        ),
        TermuxPackage(
            "termux-tasker", "Addony",
            "Addon Termux:Tasker – spouštění skriptů z Taskeru a automatizace.",
            "Nainstaluj addon Termux:Tasker z F-Droidu/GitHubu (stejný zdroj jako Termux)",
        ),
        TermuxPackage(
            "termux-float", "Addony",
            "Addon Termux:Float – plovoucí okno terminálu.",
            "Nainstaluj addon Termux:Float z F-Droidu/GitHubu (stejný zdroj jako Termux)",
        ),
    )

    /** Balíčky addonu aplikací – jméno balíčku Androidu → lidský název. */
    private val termuxAddons = listOf(
        "com.termux" to "Termux",
        "com.termux.api" to "Termux:API",
        "com.termux.boot" to "Termux:Boot",
        "com.termux.widget" to "Termux:Widget",
        "com.termux.styling" to "Termux:Styling",
        "com.termux.tasker" to "Termux:Tasker",
        "com.termux.window" to "Termux:Float",
    )

    private fun packageVersion(context: Context, packageName: String): String? = try {
        context.packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /** Je nainstalovaný samotný Termux (com.termux)? */
    fun termuxInstalled(context: Context): Boolean =
        packageVersion(context, "com.termux") != null

    /** Stav Termuxu a addonů včetně verze a oprávnění RUN_COMMAND. */
    fun termuxStatus(context: Context): String {
        val lines = termuxAddons.map { (packageName, label) ->
            val version = packageVersion(context, packageName)
            if (version != null) {
                "$label ($packageName): nainstalováno, verze $version"
            } else {
                "$label ($packageName): nenainstalováno"
            }
        }
        val runCommand = context.checkSelfPermission("com.termux.permission.RUN_COMMAND") ==
            PackageManager.PERMISSION_GRANTED
        return buildString {
            appendLine("Termux a addony:")
            lines.forEach { appendLine("  $it") }
            appendLine(
                "Oprávnění RUN_COMMAND pro ACID FLASH: " +
                    if (runCommand) "povoleno" else "nepovoleno (nutné pro spouštění příkazů z aplikace)",
            )
            if (!termuxInstalled(context)) {
                appendLine(
                    "Termux nainstaluj jen z F-Droidu nebo GitHubu – verze z Google Play " +
                        "je zastaralá a addony s ní nefungují.",
                )
            }
        }.trim()
    }

    /**
     * Spustí příkaz v Termuxu přes oficiální RUN_COMMAND intent.
     * Výstup se do aplikace nevrací (fire-and-forget) – běží v relaci
     * Termuxu, případně na pozadí. Při chybě vrátí český návod.
     */
    fun runInTermux(context: Context, command: String, background: Boolean = false): String {
        if (command.isBlank()) return "Příkaz je prázdný – není co spustit."
        if (!termuxInstalled(context)) {
            return "Termux (com.termux) není nainstalovaný.\n" +
                "Nainstaluj ho z F-Droidu nebo GitHubu (ne z Google Play, ta verze je " +
                "zastaralá), pak v Termuxu povol externí aplikace a zkus to znovu."
        }
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            component = ComponentName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", command))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
            // 0 = nová relace a otevřít Termux, 2 = nová relace bez otevření.
            putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", if (background) "2" else "0")
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            if (background) {
                "Příkaz odeslán do Termuxu na pozadí: $command\n" +
                    "Výstup se sem nevrací – přesměruj ho do souboru (např. >> ~/vystup.log), " +
                    "nebo příkaz spusť v popředí."
            } else {
                "Příkaz odeslán do Termuxu: $command\n" +
                    "Běží v nové relaci Termuxu, výstup uvidíš tam."
            }
        } catch (e: Exception) {
            "Příkaz se nepodařilo odeslat do Termuxu: ${e.message}\n" +
                "Zkontroluj:\n" +
                "1) V Termuxu je v ~/.termux/termux.properties řádek allow-external-apps=true " +
                "(po úpravě Termux úplně ukonči a znovu spusť).\n" +
                "2) ACID FLASH má povolené oprávnění „Spouštět příkazy v Termuxu“ " +
                "(com.termux.permission.RUN_COMMAND) v nastavení aplikace.\n" +
                "3) Termux i addony jsou ze stejného zdroje (F-Droid/GitHub), ne z Google Play.\n" +
                "4) Termux není zastavený optimalizací baterie – povol mu běh na pozadí."
        }
    }

    private val packageNameRegex = Regex("[a-z0-9][a-z0-9+._-]*")

    /**
     * Příkaz pro instalaci balíčků: `pkg update && pkg install -y …`.
     * Názvy se validují a deduplikují; neplatný název vyhodí výjimku.
     */
    fun installPackagesCommand(names: List<String>): String {
        val cleaned = names.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        require(cleaned.isNotEmpty()) { "Není vybraný žádný balíček." }
        val invalid = cleaned.filter { !it.matches(packageNameRegex) }
        require(invalid.isEmpty()) {
            "Neplatné názvy balíčků: ${invalid.joinToString(", ")}. " +
                "Povolená jsou malá písmena, čísla a znaky + . _ -"
        }
        return "pkg update && pkg install -y " + cleaned.joinToString(" ")
    }

    /** Český katalog příkazů Termuxu (příkaz → vysvětlení). */
    fun termuxCommands(): List<Pair<String, String>> = listOf(
        "pkg update" to "Aktualizuje seznam balíčků z repozitářů.",
        "pkg upgrade" to "Aktualizuje všechny nainstalované balíčky.",
        "pkg install -y git" to "Nainstaluje balíček (zde git) bez potvrzování.",
        "pkg uninstall git" to "Odinstaluje balíček.",
        "pkg search python" to "Hledá balíčky podle názvu/popisu.",
        "pkg show git" to "Detail balíčku: verze, velikost, závislosti.",
        "pkg files git" to "Seznam souborů, které balíček nainstaloval.",
        "pkg list-installed" to "Všechny nainstalované balíčky.",
        "pkg clean" to "Vyčistí stažené .deb balíčky z cache.",
        "apt update && apt upgrade" to "Totéž přes apt (pkg je nadstavba nad apt).",
        "termux-setup-storage" to "Povolí přístup k úložišti telefonu, vytvoří ~/storage.",
        "termux-change-repo" to "Výběr zrcadla repozitáře (pomáhá při pomalém/chybném stahování).",
        "termux-info" to "Informace o zařízení a instalaci Termuxu (pro hlášení chyb).",
        "termux-open soubor.pdf" to "Otevře soubor v příslušné Android aplikaci.",
        "termux-open-url https://example.com" to "Otevře URL v prohlížeči.",
        "termux-share soubor.txt" to "Nasdílí soubor přes Android sdílení.",
        "termux-reload-settings" to "Načte znovu ~/.termux/termux.properties.",
        "termux-wake-lock" to "Zabrání uspání CPU (pro dlouhé úlohy a sshd).",
        "termux-wake-unlock" to "Uvolní wake-lock.",
        "termux-battery-status" to "Stav baterie v JSON (vyžaduje Termux:API).",
        "termux-camera-info" to "Informace o kamerách telefonu.",
        "termux-camera-photo -c 0 ~/foto.jpg" to "Vyfotí zadní kamerou do souboru.",
        "termux-clipboard-get" to "Vypíše obsah schránky.",
        "termux-clipboard-set 'text'" to "Nastaví obsah schránky.",
        "termux-location" to "Aktuální poloha GPS/sítě v JSON.",
        "termux-notification -t 'Hotovo' -c 'Záloha dokončena'" to "Zobrazí Android notifikaci.",
        "termux-sms-list -l 5" to "Posledních 5 SMS (jen vlastní zprávy, vyžaduje oprávnění).",
        "termux-sms-send -n 123456789 'Ahoj'" to "Odešle SMS (jen na čísla, kam smíš psát).",
        "termux-toast 'Hotovo'" to "Krátká bublina (toast) na obrazovce.",
        "termux-vibrate -d 500" to "Vibrace na 500 ms.",
        "termux-wifi-connectioninfo" to "Informace o připojené Wi-Fi síti.",
        "termux-wifi-scaninfo" to "Seznam okolních Wi-Fi sítí.",
        "termux-tts-speak 'Ahoj'" to "Přečte text nahlas (TTS).",
        "termux-torch on" to "Zapne svítilnu (off vypne).",
        "termux-volume music 10" to "Nastaví hlasitost média.",
        "termux-brightness 128" to "Nastaví jas displeje (0–255).",
        "termux-sensor -l" to "Seznam senzorů telefonu.",
        "termux-telephony-deviceinfo" to "Informace o telefonní části (IMEI jen s oprávněním).",
        "proot-distro list" to "Dostupné Linux distribuce bez rootu.",
        "proot-distro install debian" to "Nainstaluje Debian do Termuxu.",
        "proot-distro login debian" to "Přihlásí se do nainstalované distribuce.",
        "sshd" to "Spustí SSH server (port 8022); heslo nastaví příkaz passwd.",
        "ssh -p 8022 uzivatel@192.168.1.50" to "Připojení z PC do Termuxu přes SSH.",
        "passwd" to "Nastavení hesla pro SSH přihlášení.",
        "chsh -s zsh" to "Změní výchozí shell.",
        "crontab -e" to "Editace plánovaných úloh (balíček cronie).",
        "crond" to "Spustí plánovač cron na pozadí.",
        "at now + 1 hour" to "Jednorázový příkaz za hodinu (balíček at).",
        "tar -czf ~/storage/shared/zaloha-home.tar.gz -C ~ ." to "Záloha domovského adresáře Termuxu do úložiště.",
        "tar -xzf zaloha-home.tar.gz -C ~" to "Obnova zálohy domovského adresáře.",
        "tsu" to "Root shell v Termuxu (balíček tsu z root-repo, jen root zařízení).",
        "sudo prikaz" to "Příkaz pod rootem přes tsu.",
        "sv up sshd" to "Služba sshd přes termux-services (sv down zastaví).",
        "df -h && du -sh ~/*" to "Volné místo a velikost složek v domově.",
    )

    /** Hotové automatizační skripty pro Termux (název → skript). */
    fun termuxAutomation(): List<Pair<String, String>> = listOf(
        "První nastavení Termuxu" to """
            #!/data/data/com.termux/files/usr/bin/bash
            # Základní nastavení po čerstvé instalaci z F-Droidu/GitHubu.
            pkg update && pkg upgrade -y
            termux-setup-storage
            pkg install -y git curl wget nano vim tmux htop openssh termux-api
            mkdir -p ~/.termux ~/.shortcuts ~/.termux/boot
            echo "Hotovo. Nezapomeň v ~/.termux/termux.properties případně povolit allow-external-apps=true."
        """.trimIndent(),
        "Vývojové prostředí" to """
            #!/data/data/com.termux/files/usr/bin/bash
            pkg update && pkg install -y git gh clang make cmake python nodejs golang rust openjdk-17 jq ripgrep fd fzf
            git config --global init.defaultBranch main
            python -m pip install --upgrade pip
            echo "Verze:"
            git --version; python --version; node --version; go version; rustc --version; java -version
        """.trimIndent(),
        "Záloha domovského adresáře" to """
            #!/data/data/com.termux/files/usr/bin/bash
            # Záloha ~ do sdíleného úložiště s datem v názvu.
            DEST=~/storage/shared/termux-zaloha
            mkdir -p "${'$'}DEST"
            tar -czf "${'$'}DEST/home-${'$'}(date +%Y%m%d-%H%M).tar.gz" -C ~ --exclude=./storage .
            ls -lh "${'$'}DEST"
            termux-notification -t "Termux záloha" -c "Domovský adresář zazálohován" 2>/dev/null || true
        """.trimIndent(),
        "SSH server z telefonu" to """
            #!/data/data/com.termux/files/usr/bin/bash
            # SSH přístup z PC do telefonu (vlastní síť). Heslo nastavíš příkazem passwd.
            pkg install -y openssh
            passwd
            sshd
            termux-wake-lock
            echo "Připoj se z PC: ssh -p 8022 ${'$'}(whoami)@${'$'}(ip -4 addr show wlan0 | grep -oP '(?<=inet )[0-9.]+')"
            echo "Bezpečnější je přihlášení klíčem: ssh-copy-id -p 8022 ${'$'}(whoami)@IP_TELEFONU"
        """.trimIndent(),
        "Cron záloha každou noc" to """
            #!/data/data/com.termux/files/usr/bin/bash
            # Denní záloha ve 3:00 přes cronie. Pro běh po restartu přidej crond do ~/.termux/boot.
            pkg install -y cronie termux-services
            mkdir -p ~/storage/shared/termux-zaloha
            (crontab -l 2>/dev/null | grep -v 'zaloha-home'; echo "0 3 * * * tar -czf ~/storage/shared/termux-zaloha/home-\$(date +\\%Y\\%m\\%d).tar.gz -C ~ --exclude=./storage . # zaloha-home") | crontab -
            crond
            crontab -l
        """.trimIndent(),
        "Termux:Boot – start po zapnutí telefonu" to """
            #!/data/data/com.termux/files/usr/bin/bash
            # Vytvoří boot skript (vyžaduje addon Termux:Boot a jeho jedno spuštění).
            mkdir -p ~/.termux/boot
            cat > ~/.termux/boot/start-sluzby.sh <<'EOF'
            #!/data/data/com.termux/files/usr/bin/bash
            termux-wake-lock
            sshd
            crond
            EOF
            chmod +x ~/.termux/boot/start-sluzby.sh
            ls -l ~/.termux/boot
        """.trimIndent(),
        "Widget zkratky na plochu" to """
            #!/data/data/com.termux/files/usr/bin/bash
            # Zkratky pro addon Termux:Widget (~/.shortcuts, pozadí v ~/.shortcuts/tasks).
            mkdir -p ~/.shortcuts/tasks
            cat > ~/.shortcuts/zaloha.sh <<'EOF'
            #!/data/data/com.termux/files/usr/bin/bash
            tar -czf ~/storage/shared/termux-zaloha/home-${'$'}(date +%Y%m%d-%H%M).tar.gz -C ~ --exclude=./storage .
            termux-toast "Záloha hotová"
            EOF
            cat > ~/.shortcuts/tasks/aktualizace.sh <<'EOF'
            #!/data/data/com.termux/files/usr/bin/bash
            pkg update && pkg upgrade -y
            termux-notification -t "Termux" -c "Aktualizace dokončena"
            EOF
            chmod +x ~/.shortcuts/zaloha.sh ~/.shortcuts/tasks/aktualizace.sh
            ls -R ~/.shortcuts
        """.trimIndent(),
        "Aktualizace všeho" to """
            #!/data/data/com.termux/files/usr/bin/bash
            pkg update && pkg upgrade -y
            pkg autoclean
            python -m pip list --outdated 2>/dev/null || true
            npm outdated -g 2>/dev/null || true
            echo "Aktualizace balíčků hotová."
        """.trimIndent(),
        "Python HTTP server (sdílení složky v síti)" to """
            #!/data/data/com.termux/files/usr/bin/bash
            # Jednoduchý server pro vlastní síť – bez hesla, po použití ukonči Ctrl+C.
            pkg install -y python
            cd ~/storage/shared || exit 1
            echo "Server běží na http://${'$'}(ip -4 addr show wlan0 | grep -oP '(?<=inet )[0-9.]+'):8000"
            python -m http.server 8000
        """.trimIndent(),
        "Stahování médií (yt-dlp, legální obsah)" to """
            #!/data/data/com.termux/files/usr/bin/bash
            # Jen vlastní nebo volně dostupný obsah. URL doplň jako argument.
            pkg install -y yt-dlp ffmpeg
            mkdir -p ~/storage/shared/Download/termux-media
            yt-dlp -P ~/storage/shared/Download/termux-media -f "bv*[height<=1080]+ba/b" "${'$'}1"
        """.trimIndent(),
        "Sken vlastní sítě" to """
            #!/data/data/com.termux/files/usr/bin/bash
            # Přehled zařízení ve vlastní Wi-Fi síti. Skenuj jen sítě, které vlastníš.
            pkg install -y nmap iproute2
            SUBNET=${'$'}(ip -4 addr show wlan0 | grep -oP '(?<=inet )[0-9.]+/[0-9]+')
            echo "Skenuji vlastní síť: ${'$'}SUBNET"
            nmap -sn "${'$'}SUBNET"
        """.trimIndent(),
        "Stav telefonu do notifikace" to """
            #!/data/data/com.termux/files/usr/bin/bash
            # Baterie a volné místo (vyžaduje Termux:API addon + balíček termux-api).
            BATERIE=${'$'}(termux-battery-status 2>/dev/null | grep -oP '(?<="percentage": )[0-9]+')
            MISTO=${'$'}(df -h ~/storage/shared | tail -n 1 | awk '{print ${'$'}4}')
            termux-notification -t "Stav telefonu" -c "Baterie ${'$'}BATERIE %, volné místo ${'$'}MISTO"
            termux-toast "Baterie ${'$'}BATERIE %, volno ${'$'}MISTO"
        """.trimIndent(),
    )

    /** České návody k Termuxu (název → text). */
    fun termuxGuides(): List<Pair<String, String>> = listOf(
        "Instalace – jen F-Droid nebo GitHub" to """
            Termux instaluj výhradně z F-Droidu nebo z GitHubu (releases projektu).
            Verze z Google Play je zastaralá, neaktualizuje se a addony z jiného
            zdroje s ní kvůli odlišnému podpisu nefungují. Termux i všechny addony
            (API, Boot, Widget, Styling, Tasker, Float) musí být ze stejného zdroje.
            Po instalaci: pkg update && pkg upgrade, termux-setup-storage.
        """.trimIndent(),
        "Úložiště telefonu" to """
            Příkaz termux-setup-storage požádá o oprávnění a vytvoří ~/storage
            s odkazy: shared (celé interní úložiště), downloads, dcim, pictures…
            Bez něj Termux vidí jen vlastní domov ~/. Soubory mimo Termux ukládej
            do ~/storage/shared, ať přežijí odinstalaci aplikace.
        """.trimIndent(),
        "Root a tsu" to """
            Na rootnutém zařízení: pkg install root-repo && pkg install tsu.
            Pak „tsu“ otevře root shell a „sudo prikaz“ spustí jeden příkaz pod rootem.
            Pozor: root v Termuxu umí poškodit systém stejně jako kdekoli jinde;
            zálohuj a nepouštěj cizí skripty pod rootem. Bez rootu pomůže proot-distro.
        """.trimIndent(),
        "SSH přístup z PC" to """
            pkg install openssh, nastav heslo příkazem passwd a spusť sshd
            (naslouchá na portu 8022). Z PC: ssh -p 8022 uzivatel@IP_TELEFONU.
            Bezpečnější než heslo je klíč: na PC ssh-keygen a ssh-copy-id -p 8022.
            Pro běh na pozadí použij termux-wake-lock a vypni optimalizaci baterie.
        """.trimIndent(),
        "Záloha a obnova" to """
            Záloha: tar -czf ~/storage/shared/termux-home.tar.gz -C ~ --exclude=./storage .
            Obnova na novém telefonu: nainstaluj Termux ze stejného zdroje, povol
            úložiště a rozbal: tar -xzf ~/storage/shared/termux-home.tar.gz -C ~
            Balíčky se zálohou nepřenášejí – po obnově spusť pkg update a doinstaluj,
            co potřebuješ (seznam: pkg list-installed > balicky.txt před zálohou).
        """.trimIndent(),
        "Addony" to """
            Termux:API – příkazy termux-* pro baterii, kameru, SMS, polohu, notifikace
            (nutný i balíček termux-api). Termux:Boot – skripty z ~/.termux/boot po
            startu (addon musíš po instalaci jednou spustit). Termux:Widget – zkratky
            z ~/.shortcuts na ploše. Termux:Styling – barvy a písma. Termux:Tasker –
            spouštění skriptů z Taskeru. Termux:Float – plovoucí terminál.
            Všechny addony instaluj ze stejného zdroje jako Termux.
        """.trimIndent(),
        "Spouštění z jiných aplikací (RUN_COMMAND)" to """
            Aby ACID FLASH (nebo jiná aplikace) mohla posílat příkazy do Termuxu:
            1) V ~/.termux/termux.properties nastav allow-external-apps=true.
            2) Termux úplně ukonči a znovu spusť.
            3) Aplikaci povol oprávnění com.termux.permission.RUN_COMMAND.
            Bez toho intent tiše selže. Příkazy běží s právy Termuxu – povoluj
            jen aplikacím, kterým věříš.
        """.trimIndent(),
        "Řešení problémů" to """
            Chyby stahování balíčků: termux-change-repo a vyber jiné zrcadlo, pak pkg update.
            Rozbitý balíček: dpkg --configure -a, případně apt --fix-broken install.
            „Permission denied“ u skriptu: chmod +x skript.sh a správný shebang
            #!/data/data/com.termux/files/usr/bin/bash.
            Termux se uspává: vypni optimalizaci baterie a použij termux-wake-lock.
            Plné úložiště: pkg clean, du -sh ~/* a smaž staré zálohy.
        """.trimIndent(),
        "Bezpečnost" to """
            Nespouštěj cizí skripty stylem curl … | bash, zvlášť pod rootem (tsu).
            SSH chraň klíčem místo hesla a sshd pouštěj jen ve vlastní síti.
            allow-external-apps povoluj jen kvůli aplikacím, kterým věříš – každá
            s oprávněním RUN_COMMAND pak umí v Termuxu cokoli, co umíš ty.
            Zálohy domova obsahují klíče (~/.ssh) – ukládej je na bezpečné místo.
        """.trimIndent(),
        "Linux distribuce bez rootu (proot-distro)" to """
            pkg install proot-distro, pak proot-distro list, proot-distro install debian
            a proot-distro login debian. Uvnitř běží apt jako v Debianu, ale bez rootu
            a bez systemd; výkon je nižší než nativní Termux balíčky. Hodí se pro
            nástroje, které v Termuxu nejsou.
        """.trimIndent(),
    )

    /**
     * Uloží skript do `externalFiles/termux-scripts` a nastaví spustitelnost.
     *
     * Odtud si ho uživatel zkopíruje do Termuxu, kam patří:
     * - `~/.termux/boot/` – spuštění po startu telefonu (Termux:Boot),
     * - `~/.shortcuts/` – zkratka na ploše (Termux:Widget),
     * - `~/.shortcuts/tasks/` – zkratka běžící na pozadí,
     * - nebo kamkoli do `~` a spustí ručně.
     * Kopírování jde přes sdílené úložiště (~/storage/shared) nebo SSH/scp.
     */
    fun saveScript(context: Context, name: String, script: String): File {
        val baseName = name.substringAfterLast('/').substringAfterLast('\\').trim()
        val safeName = baseName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.')
            .ifBlank { "skript" }
            .let { if (it.endsWith(".sh")) it else "$it.sh" }
        val dir = File(
            context.getExternalFilesDir(null) ?: context.filesDir,
            "termux-scripts",
        ).apply { mkdirs() }
        val file = File(dir, safeName)
        val header = "# Uloženo z ACID FLASH. Zkopíruj do Termuxu: ~/.termux/boot/ " +
            "(po startu), ~/.shortcuts/ (widget) nebo ~ a spusť ručně.\n"
        val content = when {
            script.startsWith("#!") -> script.lineSequence().first() + "\n" + header +
                script.substringAfter('\n', "")
            else -> "#!/data/data/com.termux/files/usr/bin/bash\n" + header + script
        }
        file.writeText(if (content.endsWith("\n")) content else content + "\n")
        file.setExecutable(true, false)
        return file
    }
}
