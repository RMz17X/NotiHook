# Changelog

Semua perubahan penting untuk proyek ini akan dicatat di file ini.

## Unreleased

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
