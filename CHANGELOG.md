# Changelog

## v1.0.5

### Bugfixes

- Simpan konfigurasi tidak lagi menutup layar.
- Fix audit lanjutan: batas backlog pending, status cek update, kontrak response.

## v1.0.3

### Bugfixes

- Package diganti ke `com.hijilabs.notihook` (APK lama diblokir Play Protect).
- Perbaikan bug capture, forwarding, retry, dedupe, dan riwayat notifikasi hasil audit.
- Update checker diarahkan ke repo RMz17X/NotiHook-Private.

Semua perubahan penting untuk proyek ini akan dicatat di file ini.

## v1.0.4

### Changes

- Iklan layar penuh (full-screen) dihapus dari aplikasi; NotiHook sekarang hanya menampilkan iklan banner di tab Riwayat, tab Pengaturan, dan layar konfigurasi aplikasi.

### Bugfixes

- Ganti package aplikasi dari `com.hijitoko.notihook` menjadi `com.hijilabs.notihook` (v1.0.2 diblokir Play Protect karena package lama).
- Perhatikan: karena package berubah, aplikasi lama dan yang baru adalah dua aplikasi berbeda. Riwayat notifikasi dan konfigurasi API per aplikasi tidak ikut terbawa, jadi setelah memasang versi baru konfigurasi perlu dibuat ulang.
- Cegah notifikasi yang sama tercatat dan diteruskan dua kali saat sistem mengirim ulang pembaruan notifikasi (progress, aksi, metadata) atau saat listener diikat ulang.
- Jangan hapus riwayat notifikasi yang masih menunggu pengiriman, dan potong riwayat berdasarkan urutan insert (`id`) bukan `postedAt` supaya baris lama tidak langsung terhapus.
- Batasi jumlah notifikasi yang menunggu pengiriman, dan tandai sisanya sebagai gagal (bisa dikirim ulang) supaya riwayat tidak tumbuh terus kalau perangkat lama tidak bisa menghubungi endpoint.
- Jaga agar status forward tidak menggantung di "pending" tanpa aksi: notifikasi yang tidak diteruskan ditandai sebagai dilewati, dan tombol "Kirim Ulang" kini tersedia untuk status gagal, tertunda, maupun dilewati.
- Tulis konfigurasi aplikasi (status catch dan endpoint API) dalam satu transaksi database supaya toggling dan penyimpanan endpoint tidak saling menimpa.
- Pastikan forward tetap berjalan saat listener notifikasi dimatikan: penyimpanan dan penjadwalan pengiriman tidak lagi terputus di tengah jalan.
- Tangani kegagalan ingest notifikasi tanpa membuat proses aplikasi berhenti.
- Gunakan satu koneksi HTTP bersama untuk seluruh pengiriman forwarding (sebelumnya koneksi baru dibuat untuk setiap notifikasi).
- Abaikan nilai tambahan yang rusak formatnya alih-alih membatalkan pengiriman notifikasi.
- Laporkan notifikasi yang sudah terhapus dari riwayat sebagai selesai, bukan gagal tanpa jejak.
- Perbarui alamat repositori di halaman About ke `RMz17X/NotiHook-Private` (alamat lama sudah tidak ada), dan tampilkan kode HTTP saat cek update gagal supaya penyebabnya kelihatan (repo rilis yang private atau tidak ada akan membalas 404).
- Jangan tandai forward sebagai berhasil kalau endpoint membalas dengan status di luar 2xx, dan terima respons "204 No Content"/"205 Reset Content" pada mode status/custom (endpoint webhook yang tidak mengirim body). Mode "200" tetap mensyaratkan status persis 200.
- Perbaiki deteksi status respons ketika body memakai `{"status": null}` agar nilai yang dikonfigurasi tetap dicari di body.
- Tolak additional value dengan nama field notifikasi (`title`, `text`, `pkg`, dan sejenisnya) saat menyimpan konfigurasi, karena nilainya selalu ditimpa dan sebelumnya hilang tanpa pemberitahuan.
- Tampilkan alasan kegagalan penjadwalan forwarding di riwayat, dan jangan hapus pesan error lama saat notifikasi dijadwalkan ulang.
- Catat setiap percobaan forwarding ke logcat beserta jenis error-nya agar masalah endpoint bisa ditelusuri.
- Jangan ulangi pengiriman webhook yang sudah ditolak endpoint (balasan 4xx) atau yang balannya tidak sesuai status yang diharapkan; ulangi hanya kalau server yang erred (5xx), endpoint sedang membatasi laju (429), atau request timeout (408) — dengan begitu satu notifikasi tidak terkirim berulang ke endpoint yang sama.
- Laporkan endpoint yang tidak bisa dibaca sebagai URL valid, jangan diam-diam memakai URL mentah yang tidak bisa dipanggil.
- Simpan konfigurasi aplikasi tidak lagi menutup layar konfigurasi; pengguna tetap berada di layar tersebut dan diberi tahu lewat toast "Tersimpan". Kembali ke daftar aplikasi tetap lewat tombol back.

## v1.0.2

### Features

- Tambahkan pengaturan default global untuk status respons yang diharapkan di tab Settings, dipakai sebagai nilai awal untuk aplikasi yang baru dikonfigurasi (bisa di-override per aplikasi).
- Tambahkan pengaturan status respons yang diharapkan per aplikasi (HTTP 200, status "success", atau nilai custom, default "DONE") untuk memvalidasi hasil forward.
- Tambahkan tombol "Kirim Ulang" di riwayat notifikasi untuk mengirim ulang notifikasi yang gagal diteruskan.
- Tampilkan status "Mencoba ulang…" di riwayat saat sistem auto-retry sedang berjalan.

### Bugfixes

- Izinkan forwarding ke endpoint `http://` (cleartext) yang sebelumnya diblokir sistem sehingga URL HTTP kini berfungsi.
- Tandai notifikasi sebagai `FAILED` beserta pesan error setelah percobaan forwarding habis (sebelumnya status tetap `NOT_SENT` dan kegagalan tidak terlihat).
- Batasi retry forwarding hingga 3 percobaan (sebelumnya retry tanpa batas).
- Hapus nilai default `apikey=hijilabs` yang otomatis ikut terkirim ke endpoint pengguna.
- Tutup response body HTTP pada worker forwarding untuk mencegah kebocoran koneksi.
- Pindahkan pemindaian daftar aplikasi keluar dari main thread untuk mengurangi risiko jank/ANR.
- Kecualikan database (isi notifikasi dan konfigurasi API) dari backup cloud demi privasi.
- Perbaiki deteksi akses notifikasi yang berpotensi salah-positif karena pencocokan substring.
- Perbaiki perbandingan versi agar rilis pre-release (rc/beta) tidak dianggap lebih baru saat cek update.
- Perbaiki potensi crash dari pola non-null assertion berulang pada layar konfigurasi aplikasi.

## v1.0.1

- Tampilkan iklan interstitial beberapa detik setelah halaman detail aplikasi terbuka agar tidak langsung mengganggu.
- Tambahkan pengecekan update otomatis saat startup dan tampilkan catatan rilis dari deskripsi GitHub Release.
- Tambahkan tombol cek update manual di tab About dengan toast saat tidak ada update atau saat pengecekan gagal.

## v1.0

- Rilis awal NotiHook.
- Menangkap notifikasi dari aplikasi yang dipilih.
- Menyimpan riwayat notifikasi secara lokal.
- Meneruskan payload notifikasi ke endpoint API.
