# Catatan Teknis — FiberFix (HG6243C RP2726)

## Akar masalah

Pada build RP2726 dengan profil custom INDONESIA_IMI, tiga hal hilang setelah
boot (dan rule tidak pernah/tidak lagi dibuat):

1. **Web ANI** (`input_ext_access_web_ani`): `l3mng` membuat `/fhconf/web_ani_init`,
   lalu `webs` saat init mengosongkan chain tersebut dan menghapus flag tanpa
   menambah rule ACCEPT.
2. **WAN ACL multipro** (`input_ext_ds_acl`): `config_fw()` hanya memanggil
   `config_fw_acl_multi_pro()` bila field custom `+0x2f4 == 1` (nilainya 0).
3. **TR-069 ACS** (`input_tr069_access`): `l3_notify_firewall()` hanya memanggil
   update rule untuk connectionMode bitmask `0x30105`; PPPoE WAN memakai
   connectionMode=1, sehingga rule ACCEPT port 7547 tidak dibuat. Boot juga
   mereset `/fhconf/l3_TR069_ifname` menjadi `tr069_wan=NULL`.

## Perbaikan final

Hook idempoten `/fhconf/ppp/ip-up` (md5 `8e6812e40b11d1cbc39e3f840e381b76`):

- membaca `/fhconf/local_access_ctrl` → rule web ANI 80/443
- parse WAN ACL list 355 byte di `/fhconf/l3_advance.dat` offset 16022 →
  rule `input_ext_ds_acl` + final DROP
- membaca `/fhconf/l3_acs_connect_port` → rule ACCEPT TR-069 di `ppp0`
- menulis ulang `/fhconf/l3_TR069_ifname` (32 byte, NUL padded)

Tidak mengubah `/fhrom` dan tidak flash firmware.

## Bootstrap installer (Config Restore)

Fitur Config Restore (`/goform/cfg_upload`) mengekstrak arsip `.config` sebagai
root ke `/fhconf/`. Format yang diterima: `tar.gz` diikuti 4 byte CRC32
little-endian (algoritma tabel CRC32 init `0xffffffff`, tanpa final XOR).

FiberFix mengunggah tar berisi `ppp/ip-up` (hook final + blok debug) dan
`root_debug`, yang memicu reboot. Saat PPPoE `ip-up`, blok debug menambah rule
ACCEPT sementara port 27 di `br+` dan menjalankan
`/bin/busybox telnetd -p 27 -l /bin/sh`. App kemudian:

1. konek root shell port 27
2. upload hook final bersih ke `/fhconf/ppp/ip-up` (md5 diverifikasi)
3. jalankan hook dan verifikasi rule
4. hapus `root_debug`, hapus rule ACCEPT port 27, matikan telnetd debug
5. verifikasi port 23/26/27 tertutup

Rollback mengunggah `/fhrom/fhconf/ip-up` (hook bawaan) lewat jalur yang sama
tanpa blok debug, lalu menunggu ONU kembali online.

## Kompatibilitas

Profil `hg6243c_rp2726` diuji pada HG6243C software RP2726 / hardware
`WKE2.094.278A11`. Build HG lain memerlukan profil dan hook sendiri; jangan
anggap offset/chain sama tanpa verifikasi di lab.
