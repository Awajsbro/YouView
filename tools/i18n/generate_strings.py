#!/usr/bin/env python3
"""Generate values-*/strings.xml for youView locales from a single catalog."""
from __future__ import annotations

import html
import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
RES = ROOT / "app" / "src" / "main" / "res"

# Android resource directory suffix → BCP47 used in settings.
LOCALES = {
    "": "en",  # default / English fallback
    "-fr": "fr",
    "-es": "es",
    "-pt-rBR": "pt-BR",
    "-de": "de",
    "-it": "it",
    "-ru": "ru",
    "-ar": "ar",
    "-hi": "hi",
    "-zh-rCN": "zh-CN",
    "-ja": "ja",
    "-ko": "ko",
    "-in": "id",  # Indonesian
    "-tr": "tr",
}

# key → { locale_tag → text }. Locale tags match LOCALES values.
STRINGS: dict[str, dict[str, str]] = {
    "app_name": {
        "en": "youView", "fr": "youView", "es": "youView", "pt-BR": "youView",
        "de": "youView", "it": "youView", "ru": "youView", "ar": "youView",
        "hi": "youView", "zh-CN": "youView", "ja": "youView", "ko": "youView",
        "id": "youView", "tr": "youView",
    },
    "tab_home": {
        "en": "Home", "fr": "Accueil", "es": "Inicio", "pt-BR": "Início",
        "de": "Start", "it": "Home", "ru": "Главная", "ar": "الرئيسية",
        "hi": "होम", "zh-CN": "首页", "ja": "ホーム", "ko": "홈",
        "id": "Beranda", "tr": "Ana sayfa",
    },
    "tab_shorts": {
        "en": "Shorts", "fr": "Shorts", "es": "Shorts", "pt-BR": "Shorts",
        "de": "Shorts", "it": "Shorts", "ru": "Shorts", "ar": "Shorts",
        "hi": "Shorts", "zh-CN": "Shorts", "ja": "ショート", "ko": "Shorts",
        "id": "Shorts", "tr": "Shorts",
    },
    "tab_subscriptions": {
        "en": "Subscriptions", "fr": "Abonnements", "es": "Suscripciones", "pt-BR": "Inscrições",
        "de": "Abos", "it": "Iscriviti", "ru": "Подписки", "ar": "الاشتراكات",
        "hi": "सदस्यताएँ", "zh-CN": "订阅", "ja": "登録チャンネル", "ko": "구독",
        "id": "Langganan", "tr": "Abonelikler",
    },
    "tab_search": {
        "en": "Search", "fr": "Recherche", "es": "Buscar", "pt-BR": "Pesquisar",
        "de": "Suche", "it": "Cerca", "ru": "Поиск", "ar": "بحث",
        "hi": "खोजें", "zh-CN": "搜索", "ja": "検索", "ko": "검색",
        "id": "Telusuri", "tr": "Ara",
    },
    "tab_library": {
        "en": "You", "fr": "Vous", "es": "Tú", "pt-BR": "Você",
        "de": "Du", "it": "Tu", "ru": "Вы", "ar": "أنت",
        "hi": "आप", "zh-CN": "我", "ja": "ライブラリ", "ko": "나",
        "id": "Anda", "tr": "Siz",
    },
    "tab_queue": {
        "en": "Queue", "fr": "File", "es": "Cola", "pt-BR": "Fila",
        "de": "Warteschlange", "it": "Coda", "ru": "Очередь", "ar": "قائمة الانتظار",
        "hi": "कतार", "zh-CN": "队列", "ja": "キュー", "ko": "대기열",
        "id": "Antre", "tr": "Sıra",
    },
    "mini_close": {
        "en": "Close", "fr": "Fermer", "es": "Cerrar", "pt-BR": "Fechar",
        "de": "Schließen", "it": "Chiudi", "ru": "Закрыть", "ar": "إغلاق",
        "hi": "बंद करें", "zh-CN": "关闭", "ja": "閉じる", "ko": "닫기",
        "id": "Tutup", "tr": "Kapat",
    },
    "player_open_queue": {
        "en": "Play queue", "fr": "File de lecture", "es": "Cola de reproducción", "pt-BR": "Fila de reprodução",
        "de": "Wiedergabeliste", "it": "Coda di riproduzione", "ru": "Очередь воспроизведения", "ar": "قائمة التشغيل",
        "hi": "प्ले कतार", "zh-CN": "播放队列", "ja": "再生キュー", "ko": "재생 대기열",
        "id": "Antre putar", "tr": "Oynatma sırası",
    },
    "player_search_comments": {
        "en": "Comments", "fr": "Commentaires", "es": "Comentarios", "pt-BR": "Comentários",
        "de": "Kommentare", "it": "Commenti", "ru": "Комментарии", "ar": "التعليقات",
        "hi": "टिप्पणियाँ", "zh-CN": "评论", "ja": "コメント", "ko": "댓글",
        "id": "Komentar", "tr": "Yorumlar",
    },
    "player_pull_down": {
        "en": "Swipe down to minimize the player", "fr": "Glisser vers le bas pour réduire le lecteur",
        "es": "Desliza hacia abajo para minimizar el reproductor", "pt-BR": "Deslize para baixo para minimizar o player",
        "de": "Nach unten wischen, um den Player zu verkleinern", "it": "Scorri verso il basso per ridurre il player",
        "ru": "Проведите вниз, чтобы свернуть плеер", "ar": "اسحب لأسفل لتصغير المشغّل",
        "hi": "प्लेयर छोटा करने के लिए नीचे स्वाइप करें", "zh-CN": "向下滑动以最小化播放器",
        "ja": "下にスワイプしてプレーヤーを最小化", "ko": "아래로 밀어 플레이어 축소",
        "id": "Geser ke bawah untuk perkecil pemutar", "tr": "Oynatıcıyı küçültmek için aşağı kaydırın",
    },
    "queue_title": {
        "en": "Play queue", "fr": "File de lecture", "es": "Cola de reproducción", "pt-BR": "Fila de reprodução",
        "de": "Wiedergabeliste", "it": "Coda di riproduzione", "ru": "Очередь воспроизведения", "ar": "قائمة التشغيل",
        "hi": "प्ले कतार", "zh-CN": "播放队列", "ja": "再生キュー", "ko": "재생 대기열",
        "id": "Antre putar", "tr": "Oynatma sırası",
    },
    "queue_now_playing": {
        "en": "Now playing", "fr": "En cours", "es": "En reproducción", "pt-BR": "Em reprodução",
        "de": "Wird wiedergegeben", "it": "In riproduzione", "ru": "Сейчас играет", "ar": "قيد التشغيل",
        "hi": "अभी चल रहा है", "zh-CN": "正在播放", "ja": "再生中", "ko": "재생 중",
        "id": "Sedang diputar", "tr": "Şimdi oynatılıyor",
    },
    "queue_empty": {
        "en": "No videos in the queue. Open a video, or add one from another video’s ⋮ menu.",
        "fr": "Aucune vidéo dans la file. Ouvrez une vidéo, ou ajoutez-en depuis le menu ⋮ d’une autre vidéo.",
        "es": "No hay vídeos en la cola. Abre un vídeo o añade uno desde el menú ⋮ de otro vídeo.",
        "pt-BR": "Nenhum vídeo na fila. Abra um vídeo ou adicione um pelo menu ⋮ de outro vídeo.",
        "de": "Keine Videos in der Warteschlange. Öffne ein Video oder füge eines über das ⋮-Menü eines anderen Videos hinzu.",
        "it": "Nessun video in coda. Apri un video oppure aggiungine uno dal menu ⋮ di un altro video.",
        "ru": "В очереди нет видео. Откройте видео или добавьте его из меню ⋮ другого ролика.",
        "ar": "لا توجد فيديوهات في قائمة الانتظار. افتح فيديو أو أضفه من قائمة ⋮ لفيديو آخر.",
        "hi": "कतार में कोई वीडियो नहीं। कोई वीडियो खोलें, या किसी अन्य वीडियो के ⋮ मेनू से जोड़ें।",
        "zh-CN": "队列中没有视频。打开一个视频，或从其他视频的 ⋮ 菜单添加。",
        "ja": "キューに動画がありません。動画を開くか、別の動画の ⋮ メニューから追加してください。",
        "ko": "대기열에 동영상이 없습니다. 동영상을 열거나 다른 동영상의 ⋮ 메뉴에서 추가하세요.",
        "id": "Tidak ada video di antrean. Buka video, atau tambahkan dari menu ⋮ video lain.",
        "tr": "Sırada video yok. Bir video açın veya başka bir videonun ⋮ menüsünden ekleyin.",
    },
    "queue_add_label": {
        "en": "Add to queue", "fr": "Ajouter à la file", "es": "Añadir a la cola", "pt-BR": "Adicionar à fila",
        "de": "Zur Warteschlange", "it": "Aggiungi alla coda", "ru": "Добавить в очередь", "ar": "إضافة إلى قائمة الانتظار",
        "hi": "कतार में जोड़ें", "zh-CN": "添加到队列", "ja": "キューに追加", "ko": "대기열에 추가",
        "id": "Tambahkan ke antrean", "tr": "Sıraya ekle",
    },
    "queue_clear": {
        "en": "Clear", "fr": "Vider", "es": "Vaciar", "pt-BR": "Limpar",
        "de": "Leeren", "it": "Svuota", "ru": "Очистить", "ar": "مسح",
        "hi": "साफ़ करें", "zh-CN": "清空", "ja": "クリア", "ko": "비우기",
        "id": "Hapus", "tr": "Temizle",
    },
    "queue_added": {
        "en": "Video added to queue", "fr": "Vidéo ajoutée à la file", "es": "Vídeo añadido a la cola", "pt-BR": "Vídeo adicionado à fila",
        "de": "Video zur Warteschlange hinzugefügt", "it": "Video aggiunto alla coda", "ru": "Видео добавлено в очередь", "ar": "تمت إضافة الفيديو إلى قائمة الانتظار",
        "hi": "वीडियो कतार में जोड़ा गया", "zh-CN": "已将视频添加到队列", "ja": "動画をキューに追加しました", "ko": "대기열에 동영상을 추가했습니다",
        "id": "Video ditambahkan ke antrean", "tr": "Video sıraya eklendi",
    },
    "queue_already": {
        "en": "This video is already in the queue", "fr": "Cette vidéo est déjà dans la file",
        "es": "Este vídeo ya está en la cola", "pt-BR": "Este vídeo já está na fila",
        "de": "Dieses Video ist bereits in der Warteschlange", "it": "Questo video è già in coda",
        "ru": "Это видео уже в очереди", "ar": "هذا الفيديو موجود بالفعل في قائمة الانتظار",
        "hi": "यह वीडियो पहले से कतार में है", "zh-CN": "此视频已在队列中",
        "ja": "この動画はすでにキューにあります", "ko": "이 동영상은 이미 대기열에 있습니다",
        "id": "Video ini sudah ada di antrean", "tr": "Bu video zaten sırada",
    },
    "queue_removed": {
        "en": "Video removed", "fr": "Vidéo retirée", "es": "Vídeo eliminado", "pt-BR": "Vídeo removido",
        "de": "Video entfernt", "it": "Video rimosso", "ru": "Видео удалено", "ar": "تمت إزالة الفيديو",
        "hi": "वीडियो हटाया गया", "zh-CN": "已移除视频", "ja": "動画を削除しました", "ko": "동영상을 제거했습니다",
        "id": "Video dihapus", "tr": "Video kaldırıldı",
    },
    "queue_drag_handle": {
        "en": "Reorder", "fr": "Réorganiser", "es": "Reordenar", "pt-BR": "Reordenar",
        "de": "Neu anordnen", "it": "Riordina", "ru": "Изменить порядок", "ar": "إعادة الترتيب",
        "hi": "क्रम बदलें", "zh-CN": "重新排序", "ja": "並べ替え", "ko": "순서 변경",
        "id": "Ubah urutan", "tr": "Yeniden sırala",
    },
    "comment_search_hint": {
        "en": "Search comments", "fr": "Rechercher dans les commentaires", "es": "Buscar en los comentarios", "pt-BR": "Pesquisar nos comentários",
        "de": "Kommentare durchsuchen", "it": "Cerca nei commenti", "ru": "Поиск по комментариям", "ar": "البحث في التعليقات",
        "hi": "टिप्पणियाँ खोजें", "zh-CN": "搜索评论", "ja": "コメントを検索", "ko": "댓글 검색",
        "id": "Cari di komentar", "tr": "Yorumlarda ara",
    },
    "notification_channel": {
        "en": "Playback", "fr": "Lecture", "es": "Reproducción", "pt-BR": "Reprodução",
        "de": "Wiedergabe", "it": "Riproduzione", "ru": "Воспроизведение", "ar": "التشغيل",
        "hi": "प्लेबैक", "zh-CN": "播放", "ja": "再生", "ko": "재생",
        "id": "Pemutaran", "tr": "Oynatma",
    },
    "notification_playing": {
        "en": "Playing", "fr": "Lecture en cours", "es": "Reproduciendo", "pt-BR": "Reproduzindo",
        "de": "Wird wiedergegeben", "it": "In riproduzione", "ru": "Воспроизведение", "ar": "قيد التشغيل",
        "hi": "चल रहा है", "zh-CN": "正在播放", "ja": "再生中", "ko": "재생 중",
        "id": "Sedang diputar", "tr": "Oynatılıyor",
    },
    "action_play": {
        "en": "Play", "fr": "Lecture", "es": "Reproducir", "pt-BR": "Reproduzir",
        "de": "Wiedergeben", "it": "Riproduci", "ru": "Воспроизвести", "ar": "تشغيل",
        "hi": "चलाएँ", "zh-CN": "播放", "ja": "再生", "ko": "재생",
        "id": "Putar", "tr": "Oynat",
    },
    "action_pause": {
        "en": "Pause", "fr": "Pause", "es": "Pausa", "pt-BR": "Pausar",
        "de": "Pause", "it": "Pausa", "ru": "Пауза", "ar": "إيقاف مؤقت",
        "hi": "रोकें", "zh-CN": "暂停", "ja": "一時停止", "ko": "일시중지",
        "id": "Jeda", "tr": "Duraklat",
    },
    "action_next": {
        "en": "Next", "fr": "Suivant", "es": "Siguiente", "pt-BR": "Próximo",
        "de": "Weiter", "it": "Avanti", "ru": "Далее", "ar": "التالي",
        "hi": "अगला", "zh-CN": "下一个", "ja": "次へ", "ko": "다음",
        "id": "Berikutnya", "tr": "Sonraki",
    },
    "blocked_navigation": {
        "en": "Navigation limited to YouTube", "fr": "Navigation limitée à YouTube",
        "es": "Navegación limitada a YouTube", "pt-BR": "Navegação limitada ao YouTube",
        "de": "Navigation auf YouTube beschränkt", "it": "Navigazione limitata a YouTube",
        "ru": "Навигация ограничена YouTube", "ar": "التنقل مقتصر على YouTube",
        "hi": "नेविगेशन केवल YouTube तक सीमित", "zh-CN": "导航仅限于 YouTube",
        "ja": "YouTube 内のみ移動できます", "ko": "YouTube로만 이동할 수 있습니다",
        "id": "Navigasi terbatas ke YouTube", "tr": "Gezinme YouTube ile sınırlı",
    },
    "signin_hint": {
        "en": "Sign in with Google to see your subscriptions.",
        "fr": "Connectez-vous avec Google pour retrouver vos abonnements.",
        "es": "Inicia sesión con Google para ver tus suscripciones.",
        "pt-BR": "Entre com o Google para ver suas inscrições.",
        "de": "Melde dich mit Google an, um deine Abos zu sehen.",
        "it": "Accedi con Google per vedere le tue iscrizioni.",
        "ru": "Войдите через Google, чтобы увидеть подписки.",
        "ar": "سجّل الدخول باستخدام Google لعرض اشتراكاتك.",
        "hi": "अपनी सदस्यताएँ देखने के लिए Google से साइन इन करें।",
        "zh-CN": "使用 Google 登录以查看你的订阅。",
        "ja": "登録チャンネルを表示するには Google でログインしてください。",
        "ko": "구독을 보려면 Google로 로그인하세요.",
        "id": "Masuk dengan Google untuk melihat subscription Anda.",
        "tr": "Aboneliklerinizi görmek için Google ile oturum açın.",
    },
    "update_check": {
        "en": "Check for updates", "fr": "Vérifier les mises à jour", "es": "Buscar actualizaciones", "pt-BR": "Verificar atualizações",
        "de": "Nach Updates suchen", "it": "Controlla aggiornamenti", "ru": "Проверить обновления", "ar": "التحقق من التحديثات",
        "hi": "अपडेट जांचें", "zh-CN": "检查更新", "ja": "更新を確認", "ko": "업데이트 확인",
        "id": "Periksa pembaruan", "tr": "Güncellemeleri denetle",
    },
    "update_not_configured": {
        "en": "No update URL is configured yet.",
        "fr": "Aucune adresse de mise à jour n’est encore configurée.",
        "es": "Todavía no hay una URL de actualización configurada.",
        "pt-BR": "Nenhum endereço de atualização está configurado ainda.",
        "de": "Es ist noch keine Update-URL konfiguriert.",
        "it": "Nessun URL di aggiornamento è ancora configurato.",
        "ru": "Адрес обновления ещё не настроен.",
        "ar": "لم يتم تكوين عنوان تحديث بعد.",
        "hi": "अभी तक कोई अपडेट पता कॉन्फ़िगर नहीं है।",
        "zh-CN": "尚未配置更新地址。",
        "ja": "更新用の URL がまだ設定されていません。",
        "ko": "아직 업데이트 주소가 설정되지 않았습니다.",
        "id": "Belum ada URL pembaruan yang dikonfigurasi.",
        "tr": "Henüz bir güncelleme adresi yapılandırılmadı.",
    },
    "update_none": {
        "en": "youView is up to date.", "fr": "youView est à jour.", "es": "youView está actualizado.", "pt-BR": "youView está atualizado.",
        "de": "youView ist aktuell.", "it": "youView è aggiornato.", "ru": "youView уже обновлён.", "ar": "youView محدّث.",
        "hi": "youView अपडेट है।", "zh-CN": "youView 已是最新版本。", "ja": "youView は最新です。", "ko": "youView가 최신 상태입니다.",
        "id": "youView sudah terbaru.", "tr": "youView güncel.",
    },
    "update_available_title": {
        "en": "Update available", "fr": "Mise à jour disponible", "es": "Actualización disponible", "pt-BR": "Atualização disponível",
        "de": "Update verfügbar", "it": "Aggiornamento disponibile", "ru": "Доступно обновление", "ar": "يتوفر تحديث",
        "hi": "अपडेट उपलब्ध", "zh-CN": "有可用更新", "ja": "更新があります", "ko": "업데이트 가능",
        "id": "Pembaruan tersedia", "tr": "Güncelleme var",
    },
    "update_available_message": {
        "en": "Version %1$s is available. Download and install?",
        "fr": "La version %1$s est disponible. Télécharger et installer ?",
        "es": "La versión %1$s está disponible. ¿Descargar e instalar?",
        "pt-BR": "A versão %1$s está disponível. Baixar e instalar?",
        "de": "Version %1$s ist verfügbar. Herunterladen und installieren?",
        "it": "È disponibile la versione %1$s. Scaricare e installare?",
        "ru": "Доступна версия %1$s. Скачать и установить?",
        "ar": "الإصدار %1$s متاح. هل تريد التنزيل والتثبيت؟",
        "hi": "संस्करण %1$s उपलब्ध है। डाउनलोड करके इंस्टॉल करें?",
        "zh-CN": "版本 %1$s 可用。要下载并安装吗？",
        "ja": "バージョン %1$s が利用できます。ダウンロードしてインストールしますか？",
        "ko": "버전 %1$s을(를) 사용할 수 있습니다. 다운로드하고 설치할까요?",
        "id": "Versi %1$s tersedia. Unduh dan instal?",
        "tr": "Sürüm %1$s kullanılabilir. İndirip kurulsun mu?",
    },
    "update_install": {
        "en": "Install", "fr": "Installer", "es": "Instalar", "pt-BR": "Instalar",
        "de": "Installieren", "it": "Installa", "ru": "Установить", "ar": "تثبيت",
        "hi": "इंस्टॉल", "zh-CN": "安装", "ja": "インストール", "ko": "설치",
        "id": "Instal", "tr": "Kur",
    },
    "update_later": {
        "en": "Later", "fr": "Plus tard", "es": "Más tarde", "pt-BR": "Mais tarde",
        "de": "Später", "it": "Più tardi", "ru": "Позже", "ar": "لاحقًا",
        "hi": "बाद में", "zh-CN": "稍后", "ja": "後で", "ko": "나중에",
        "id": "Nanti", "tr": "Sonra",
    },
    "update_error": {
        "en": "Update failed: %1$s", "fr": "Mise à jour impossible : %1$s", "es": "Error de actualización: %1$s", "pt-BR": "Falha na atualização: %1$s",
        "de": "Update fehlgeschlagen: %1$s", "it": "Aggiornamento non riuscito: %1$s", "ru": "Не удалось обновить: %1$s", "ar": "فشل التحديث: %1$s",
        "hi": "अपडेट विफल: %1$s", "zh-CN": "更新失败：%1$s", "ja": "更新に失敗しました: %1$s", "ko": "업데이트 실패: %1$s",
        "id": "Pembaruan gagal: %1$s", "tr": "Güncelleme başarısız: %1$s",
    },
    "update_allow_unknown": {
        "en": "Allow installs from unknown apps for youView, then try the update again.",
        "fr": "Autorisez l’installation d’applications inconnues pour youView, puis relancez la mise à jour.",
        "es": "Permite la instalación de apps desconocidas para youView y vuelve a intentarlo.",
        "pt-BR": "Autorize a instalação de apps desconhecidos para o youView e tente de novo.",
        "de": "Erlaube die Installation unbekannter Apps für youView und starte das Update erneut.",
        "it": "Consenti l’installazione di app sconosciute per youView, poi riprova l’aggiornamento.",
        "ru": "Разрешите установку неизвестных приложений для youView и повторите обновление.",
        "ar": "اسمح بتثبيت التطبيقات غير المعروفة لـ youView، ثم أعد محاولة التحديث.",
        "hi": "youView के लिए अज्ञात ऐप्स की स्थापना अनुमति दें, फिर अपडेट फिर से आज़माएँ।",
        "zh-CN": "允许 youView 安装未知应用，然后重试更新。",
        "ja": "youView の提供元不明のアプリのインストールを許可してから、もう一度更新してください。",
        "ko": "youView에 대해 알 수 없는 앱 설치를 허용한 다음 업데이트를 다시 시도하세요.",
        "id": "Izinkan pemasangan aplikasi tidak dikenal untuk youView, lalu coba pembaruan lagi.",
        "tr": "youView için bilinmeyen uygulamaların kurulumuna izin verin, sonra güncellemeyi yeniden deneyin.",
    },
    "crash_report_title": {
        "en": "youView stopped", "fr": "youView s’est arrêté", "es": "youView se detuvo", "pt-BR": "youView parou",
        "de": "youView wurde beendet", "it": "youView si è interrotto", "ru": "youView остановлен", "ar": "توقف youView",
        "hi": "youView रुक गया", "zh-CN": "youView 已停止", "ja": "youView が停止しました", "ko": "youView가 중지됨",
        "id": "youView berhenti", "tr": "youView durdu",
    },
    "crash_report_message": {
        "en": "A crash report from the previous session is available. You can share or copy it to help diagnose the issue.",
        "fr": "Un rapport de plantage de la session précédente est disponible. Vous pouvez le partager ou le copier pour faciliter le diagnostic.",
        "es": "Hay un informe de fallo de la sesión anterior. Puedes compartirlo o copiarlo para facilitar el diagnóstico.",
        "pt-BR": "Há um relatório de falha da sessão anterior. Você pode compartilhá-lo ou copiá-lo para ajudar no diagnóstico.",
        "de": "Ein Absturzbericht der vorherigen Sitzung ist verfügbar. Du kannst ihn teilen oder kopieren, um die Diagnose zu erleichtern.",
        "it": "È disponibile un report di arresto anomalo della sessione precedente. Puoi condividerlo o copiarlo per facilitare la diagnosi.",
        "ru": "Доступен отчёт о сбое предыдущего сеанса. Вы можете поделиться им или скопировать для диагностики.",
        "ar": "يتوفر تقرير تعطل من الجلسة السابقة. يمكنك مشاركته أو نسخه للمساعدة في التشخيص.",
        "hi": "पिछले सत्र की क्रैश रिपोर्ट उपलब्ध है। निदान में मदद के लिए आप इसे साझा या कॉपी कर सकते हैं।",
        "zh-CN": "上一会话的崩溃报告可用。你可以分享或复制它以便诊断。",
        "ja": "前回のセッションのクラッシュレポートがあります。共有またはコピーして診断に役立ててください。",
        "ko": "이전 세션의 비정상 종료 보고서를 사용할 수 있습니다. 공유하거나 복사하여 진단에 활용하세요.",
        "id": "Laporan kerusakan dari sesi sebelumnya tersedia. Anda dapat membagikan atau menyalinnya untuk membantu diagnosis.",
        "tr": "Önceki oturumdan bir kilitlenme raporu var. Teşhise yardımcı olmak için paylaşabilir veya kopyalayabilirsiniz.",
    },
    "crash_report_share": {
        "en": "Share", "fr": "Partager", "es": "Compartir", "pt-BR": "Compartilhar",
        "de": "Teilen", "it": "Condividi", "ru": "Поделиться", "ar": "مشاركة",
        "hi": "साझा करें", "zh-CN": "分享", "ja": "共有", "ko": "공유",
        "id": "Bagikan", "tr": "Paylaş",
    },
    "crash_report_copy": {
        "en": "Copy", "fr": "Copier", "es": "Copiar", "pt-BR": "Copiar",
        "de": "Kopieren", "it": "Copia", "ru": "Копировать", "ar": "نسخ",
        "hi": "कॉपी", "zh-CN": "复制", "ja": "コピー", "ko": "복사",
        "id": "Salin", "tr": "Kopyala",
    },
    "crash_report_dismiss": {
        "en": "Dismiss", "fr": "Ignorer", "es": "Descartar", "pt-BR": "Ignorar",
        "de": "Verwerfen", "it": "Ignora", "ru": "Закрыть", "ar": "تجاهل",
        "hi": "खारिज करें", "zh-CN": "忽略", "ja": "閉じる", "ko": "무시",
        "id": "Tutup", "tr": "Kapat",
    },
    "crash_report_share_subject": {
        "en": "youView crash report", "fr": "Rapport de plantage youView", "es": "Informe de fallo de youView", "pt-BR": "Relatório de falha do youView",
        "de": "youView-Absturzbericht", "it": "Report di arresto anomalo di youView", "ru": "Отчёт о сбое youView", "ar": "تقرير تعطل youView",
        "hi": "youView क्रैश रिपोर्ट", "zh-CN": "youView 崩溃报告", "ja": "youView クラッシュレポート", "ko": "youView 비정상 종료 보고서",
        "id": "Laporan kerusakan youView", "tr": "youView kilitlenme raporu",
    },
    "crash_report_copied": {
        "en": "Report copied to clipboard", "fr": "Rapport copié dans le presse-papiers", "es": "Informe copiado al portapapeles", "pt-BR": "Relatório copiado para a área de transferência",
        "de": "Bericht in die Zwischenablage kopiert", "it": "Report copiato negli appunti", "ru": "Отчёт скопирован в буфер обмена", "ar": "تم نسخ التقرير إلى الحافظة",
        "hi": "रिपोर्ट क्लिपबोर्ड पर कॉपी की गई", "zh-CN": "报告已复制到剪贴板", "ja": "レポートをクリップボードにコピーしました", "ko": "보고서가 클립보드에 복사됨",
        "id": "Laporan disalin ke papan klip", "tr": "Rapor panoya kopyalandı",
    },
    "settings_title": {
        "en": "youView settings", "fr": "Réglages youView", "es": "Ajustes de youView", "pt-BR": "Configurações do youView",
        "de": "youView-Einstellungen", "it": "Impostazioni youView", "ru": "Настройки youView", "ar": "إعدادات youView",
        "hi": "youView सेटिंग्स", "zh-CN": "youView 设置", "ja": "youView 設定", "ko": "youView 설정",
        "id": "Pengaturan youView", "tr": "youView ayarları",
    },
    "settings_back": {
        "en": "Back", "fr": "Retour", "es": "Atrás", "pt-BR": "Voltar",
        "de": "Zurück", "it": "Indietro", "ru": "Назад", "ar": "رجوع",
        "hi": "वापस", "zh-CN": "返回", "ja": "戻る", "ko": "뒤로",
        "id": "Kembali", "tr": "Geri",
    },
    "settings_section_tabs": {
        "en": "Visible tabs", "fr": "Onglets visibles", "es": "Pestañas visibles", "pt-BR": "Abas visíveis",
        "de": "Sichtbare Tabs", "it": "Schede visibili", "ru": "Видимые вкладки", "ar": "علامات التبويب الظاهرة",
        "hi": "दिखाई देने वाले टैब", "zh-CN": "可见标签", "ja": "表示するタブ", "ko": "표시할 탭",
        "id": "Tab yang terlihat", "tr": "Görünür sekmeler",
    },
    "settings_tabs_hint": {
        "en": "The You tab stays visible so settings remain reachable. The app starts on the first visible tab.",
        "fr": "L’onglet Vous reste toujours visible pour accéder aux réglages. L’application démarre sur le premier onglet visible.",
        "es": "La pestaña Tú permanece visible para acceder a los ajustes. La app inicia en la primera pestaña visible.",
        "pt-BR": "A aba Você permanece visível para acessar as configurações. O app inicia na primeira aba visível.",
        "de": "Der Tab „Du“ bleibt sichtbar, damit die Einstellungen erreichbar sind. Die App startet mit dem ersten sichtbaren Tab.",
        "it": "La scheda Tu resta visibile per raggiungere le impostazioni. L’app si apre sulla prima scheda visibile.",
        "ru": "Вкладка «Вы» всегда видна, чтобы настройки оставались доступны. Приложение открывается на первой видимой вкладке.",
        "ar": "تبقى علامة التبويب «أنت» ظاهرة للوصول إلى الإعدادات. يبدأ التطبيق على أول علامة تبويب ظاهرة.",
        "hi": "सेटिंग्स तक पहुँच बनाए रखने के लिए «आप» टैब हमेशा दिखाई देता है। ऐप पहले दिखाई देने वाले टैब पर शुरू होता है।",
        "zh-CN": "“我”标签始终可见以便打开设置。应用会从第一个可见标签启动。",
        "ja": "設定にアクセスできるよう「ライブラリ」タブは常に表示されます。アプリは最初に表示されるタブで起動します。",
        "ko": "설정에 접근할 수 있도록 ‘나’ 탭은 항상 표시됩니다. 앱은 첫 번째 표시 탭에서 시작합니다.",
        "id": "Tab Anda tetap terlihat agar pengaturan tetap dapat diakses. Aplikasi dimulai pada tab terlihat pertama.",
        "tr": "Ayarlara erişilebilsin diye Siz sekmesi görünür kalır. Uygulama ilk görünür sekmede başlar.",
    },
    "settings_section_playback": {
        "en": "Playback", "fr": "Lecture", "es": "Reproducción", "pt-BR": "Reprodução",
        "de": "Wiedergabe", "it": "Riproduzione", "ru": "Воспроизведение", "ar": "التشغيل",
        "hi": "प्लेबैक", "zh-CN": "播放", "ja": "再生", "ko": "재생",
        "id": "Pemutaran", "tr": "Oynatma",
    },
    "settings_auto_pip": {
        "en": "Automatic picture-in-picture (Home button)",
        "fr": "Picture-in-picture automatique (bouton Accueil)",
        "es": "Picture-in-picture automático (botón Inicio)",
        "pt-BR": "Picture-in-picture automático (botão Início)",
        "de": "Automatisches Bild-im-Bild (Home-Taste)",
        "it": "Picture-in-picture automatico (pulsante Home)",
        "ru": "Автоматический режим «картинка в картинке» (кнопка «Домой»)",
        "ar": "صورة داخل صورة تلقائية (زر الصفحة الرئيسية)",
        "hi": "स्वचालित पिक्चर-इन-पिक्चर (होम बटन)",
        "zh-CN": "自动画中画（主页键）",
        "ja": "自動ピクチャー イン ピクチャー（ホームボタン）",
        "ko": "자동 화면 속 화면(홈 버튼)",
        "id": "Picture-in-picture otomatis (tombol Beranda)",
        "tr": "Otomatik resim içinde resim (Ana ekran düğmesi)",
    },
    "settings_auto_fs": {
        "en": "Automatic fullscreen in landscape",
        "fr": "Plein écran automatique en paysage",
        "es": "Pantalla completa automática en horizontal",
        "pt-BR": "Tela cheia automática no modo paisagem",
        "de": "Automatischer Vollbildmodus im Querformat",
        "it": "Schermo intero automatico in orizzontale",
        "ru": "Автоматический полноэкранный режим в альбомной ориентации",
        "ar": "ملء الشاشة تلقائيًا في الوضع الأفقي",
        "hi": "लैंडस्केप में स्वचालित पूर्ण स्क्रीन",
        "zh-CN": "横屏时自动全屏",
        "ja": "横向きで自動全画面",
        "ko": "가로 모드에서 자동 전체 화면",
        "id": "Layar penuh otomatis dalam mode lanskap",
        "tr": "Yatayda otomatik tam ekran",
    },
    "settings_hide_shorts": {
        "en": "Hide Shorts shelves in the feed",
        "fr": "Masquer les rayons Shorts dans le fil",
        "es": "Ocultar estantes de Shorts en el feed",
        "pt-BR": "Ocultar prateleiras de Shorts no feed",
        "de": "Shorts-Regale im Feed ausblenden",
        "it": "Nascondi le sezioni Shorts nel feed",
        "ru": "Скрывать полки Shorts в ленте",
        "ar": "إخفاء أقسام Shorts في الخلاصة",
        "hi": "फ़ीड में Shorts शेल्फ़ छिपाएँ",
        "zh-CN": "在信息流中隐藏 Shorts 货架",
        "ja": "フィードの Shorts 棚を非表示",
        "ko": "피드에서 Shorts 선반 숨기기",
        "id": "Sembunyikan rak Shorts di feed",
        "tr": "Akıştaki Shorts raflarını gizle",
    },
    "settings_reverse_portrait": {
        "en": "Reverse portrait", "fr": "Portrait inversé", "es": "Vertical invertido", "pt-BR": "Retrato invertido",
        "de": "Umgekehrtes Hochformat", "it": "Verticale invertito", "ru": "Перевёрнутый портрет", "ar": "عمودي معكوس",
        "hi": "उल्टा पोर्ट्रेट", "zh-CN": "反向竖屏", "ja": "上下逆の縦向き", "ko": "뒤집힌 세로 모드",
        "id": "Potret terbalik", "tr": "Ters dikey",
    },
    "settings_section_language": {
        "en": "Language", "fr": "Langue", "es": "Idioma", "pt-BR": "Idioma",
        "de": "Sprache", "it": "Lingua", "ru": "Язык", "ar": "اللغة",
        "hi": "भाषा", "zh-CN": "语言", "ja": "言語", "ko": "언어",
        "id": "Bahasa", "tr": "Dil",
    },
    "settings_language": {
        "en": "App language", "fr": "Langue de l’application", "es": "Idioma de la app", "pt-BR": "Idioma do app",
        "de": "App-Sprache", "it": "Lingua dell’app", "ru": "Язык приложения", "ar": "لغة التطبيق",
        "hi": "ऐप की भाषा", "zh-CN": "应用语言", "ja": "アプリの言語", "ko": "앱 언어",
        "id": "Bahasa aplikasi", "tr": "Uygulama dili",
    },
    "settings_language_auto": {
        "en": "Automatic (system)", "fr": "Automatique (système)", "es": "Automático (sistema)", "pt-BR": "Automático (sistema)",
        "de": "Automatisch (System)", "it": "Automatico (sistema)", "ru": "Автоматически (система)", "ar": "تلقائي (النظام)",
        "hi": "स्वचालित (सिस्टम)", "zh-CN": "自动（系统）", "ja": "自動（システム）", "ko": "자동(시스템)",
        "id": "Otomatis (sistem)", "tr": "Otomatik (sistem)",
    },
    "settings_section_about": {
        "en": "About", "fr": "À propos", "es": "Acerca de", "pt-BR": "Sobre",
        "de": "Info", "it": "Informazioni", "ru": "О приложении", "ar": "حول",
        "hi": "परिचय", "zh-CN": "关于", "ja": "情報", "ko": "정보",
        "id": "Tentang", "tr": "Hakkında",
    },
    "settings_version_fmt": {
        "en": "Version %1$s (%2$d)", "fr": "Version %1$s (%2$d)", "es": "Versión %1$s (%2$d)", "pt-BR": "Versão %1$s (%2$d)",
        "de": "Version %1$s (%2$d)", "it": "Versione %1$s (%2$d)", "ru": "Версия %1$s (%2$d)", "ar": "الإصدار %1$s (%2$d)",
        "hi": "संस्करण %1$s (%2$d)", "zh-CN": "版本 %1$s (%2$d)", "ja": "バージョン %1$s (%2$d)", "ko": "버전 %1$s (%2$d)",
        "id": "Versi %1$s (%2$d)", "tr": "Sürüm %1$s (%2$d)",
    },
    # Neutral page-injected label (no product brand in the YouTube DOM).
    "settings_entry_fallback": {
        "en": "App settings", "fr": "Réglages de l'app", "es": "Ajustes de la app", "pt-BR": "Configurações do app",
        "de": "App-Einstellungen", "it": "Impostazioni dell’app", "ru": "Настройки приложения", "ar": "إعدادات التطبيق",
        "hi": "ऐप सेटिंग्स", "zh-CN": "应用设置", "ja": "アプリ設定", "ko": "앱 설정",
        "id": "Pengaturan aplikasi", "tr": "Uygulama ayarları",
    },
    "reduce_player": {
        "en": "Minimize player", "fr": "Réduire le lecteur", "es": "Minimizar reproductor", "pt-BR": "Minimizar player",
        "de": "Player verkleinern", "it": "Riduci player", "ru": "Свернуть плеер", "ar": "تصغير المشغّل",
        "hi": "प्लेयर छोटा करें", "zh-CN": "最小化播放器", "ja": "プレーヤーを最小化", "ko": "플레이어 축소",
        "id": "Perkecil pemutar", "tr": "Oynatıcıyı küçült",
    },
}

# Plurals: key → {locale → {one, other, …}}
PLURALS: dict[str, dict[str, dict[str, str]]] = {
    "comment_search_results": {
        "en": {"one": "%d result", "other": "%d results"},
        "fr": {"one": "%d résultat", "other": "%d résultats"},
        "es": {"one": "%d resultado", "other": "%d resultados"},
        "pt-BR": {"one": "%d resultado", "other": "%d resultados"},
        "de": {"one": "%d Ergebnis", "other": "%d Ergebnisse"},
        "it": {"one": "%d risultato", "other": "%d risultati"},
        "ru": {"one": "%d результат", "few": "%d результата", "many": "%d результатов", "other": "%d результата"},
        "ar": {"zero": "%d نتيجة", "one": "نتيجة واحدة", "two": "نتيجتان", "few": "%d نتائج", "many": "%d نتيجة", "other": "%d نتيجة"},
        "hi": {"one": "%d परिणाम", "other": "%d परिणाम"},
        "zh-CN": {"other": "%d 个结果"},
        "ja": {"other": "%d 件"},
        "ko": {"other": "결과 %d개"},
        "id": {"other": "%d hasil"},
        "tr": {"one": "%d sonuç", "other": "%d sonuç"},
    },
}


def esc(text: str) -> str:
    # Preserve Android format placeholders; escape XML specials.
    return (
        text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace('"', '\\"')
        .replace("'", "\\'")
    )


def write_locale(suffix: str, tag: str) -> None:
    folder = RES / f"values{suffix}"
    folder.mkdir(parents=True, exist_ok=True)
    lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    for key, by_lang in STRINGS.items():
        text = by_lang.get(tag) or by_lang["en"]
        lines.append(f'    <string name="{key}">{esc(text)}</string>')
    for key, by_lang in PLURALS.items():
        forms = by_lang.get(tag) or by_lang["en"]
        lines.append(f'    <plurals name="{key}">')
        for qty, text in forms.items():
            lines.append(f'        <item quantity="{qty}">{esc(text)}</item>')
        lines.append("    </plurals>")
    lines.append("</resources>")
    lines.append("")
    (folder / "strings.xml").write_text("\n".join(lines), encoding="utf-8")
    print(f"wrote {folder / 'strings.xml'} ({len(STRINGS)} strings)")


def main() -> None:
    for suffix, tag in LOCALES.items():
        write_locale(suffix, tag)
    # Emit a JSON catalog for the helper extension web strings.
    web_keys = [
        "queue_add_label",
        "settings_title",
        "settings_entry_fallback",
        "comment_search_hint",
        "reduce_player",
    ]
    catalog = {k: STRINGS[k] for k in web_keys}
    out = ROOT / "compat" / "i18n.json"
    import json
    out.write_text(json.dumps(catalog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {out}")


if __name__ == "__main__":
    main()
