/*
 * «Апрель»: выгрузка адресов аптек с официального локатора.
 *
 * Открыть страницу «Адреса аптек» нужного города, например
 * https://apteka-april.ru/apteki/41-krasnodar, и запустить букмарклет.
 * Он скачает april-<город>.json для кнопки «Импорт…» в плагине.
 *
 * Координаты со страницы (schema.org GeoCoordinates) намеренно не берутся:
 * сайт ставит их по адресу, а плагин не должен создавать точки по таким
 * приблизительным координатам. Сверка идёт по адресу, а если объекта нет,
 * показывается «предположительно здесь» и точку ставит человек.
 */
(function () {
    var CARD = 'div.pharmacies li.item';
    var items = document.querySelectorAll(CARD);
    if (!items.length) {
        items = document.querySelectorAll('li[itemtype="https://schema.org/Pharmacy"]');
    }
    if (!items.length) {
        alert('Аптеки не найдены. Откройте страницу «Адреса аптек» нужного города.');
        return;
    }

    var DAY = { 'пн': 'Mo', 'вт': 'Tu', 'ср': 'We', 'чт': 'Th', 'пт': 'Fr', 'сб': 'Sa', 'вс': 'Su' };

    function normHours(raw) {
        var t = (raw || '').replace(/\s+/g, ' ').trim();
        if (!t) {
            return '';
        }
        if (/круглосуточно/i.test(t)) {
            return '24/7';
        }
        var parts = [];
        var re = /(Пн|Вт|Ср|Чт|Пт|Сб|Вс)\s*[-–]\s*(Пн|Вт|Ср|Чт|Пт|Сб|Вс)\s*(\d{1,2}:\d{2})\s*[-–]\s*(\d{1,2}:\d{2})/gi;
        var m;
        while ((m = re.exec(t)) !== null) {
            parts.push(DAY[m[1].toLowerCase()] + '-' + DAY[m[2].toLowerCase()]
                    + ' ' + m[3] + '-' + m[4]);
        }
        if (parts.length) {
            return parts.join('; ');
        }
        var daily = t.match(/ежедневно\s*(\d{1,2}:\d{2})\s*[-–]\s*(\d{1,2}:\d{2})/i);
        if (daily) {
            return 'Mo-Su ' + daily[1] + '-' + daily[2];
        }
        var plain = t.match(/(\d{1,2}:\d{2})\s*[-–]\s*(\d{1,2}:\d{2})/);
        return plain ? 'Mo-Su ' + plain[1] + '-' + plain[2] : '';
    }

    function clean(text) {
        return (text || '').replace(/\s+/g, ' ').replace(/[\s,]+$/, '').trim();
    }

    var points = [];
    for (var i = 0; i < items.length; i++) {
        var li = items[i];
        var addrEl = li.querySelector('[itemprop=streetAddress]') || li.querySelector('.address');
        var address = clean(addrEl ? addrEl.textContent : '');
        if (!address) {
            continue;
        }
        var hours = normHours((li.querySelector('.working-time') || {}).innerText || '');
        var tags = {
            amenity: 'pharmacy',
            name: 'Апрель',
            'name:ru': 'Апрель',
            brand: 'Апрель',
            'brand:wikidata': 'Q114060847',
            healthcare: 'pharmacy'
        };
        if (hours) {
            tags.opening_hours = hours;
        }
        points.push({ address: address, code: '', tags: tags });
    }

    var slug = location.pathname.split('/').filter(Boolean).pop() || 'city';
    var data = JSON.stringify({ chain: 'april', points: points }, null, 1);
    var blob = new Blob([data], { type: 'application/json' });
    var url = URL.createObjectURL(blob);
    var a = document.createElement('a');
    a.href = url;
    a.download = 'april-' + slug + '.json';
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(function () { URL.revokeObjectURL(url); }, 5000);
    alert('Готово: ' + points.length + ' аптек. Файл ' + a.download + ' сохранён в «Загрузки».');
}());
