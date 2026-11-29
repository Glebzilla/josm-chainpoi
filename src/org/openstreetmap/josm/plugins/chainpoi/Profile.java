package org.openstreetmap.josm.plugins.chainpoi;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

import org.openstreetmap.josm.data.osm.OsmPrimitive;

/**
 * Правила одной сети: как опознать её объект в OSM, что сверять и что создавать.
 */
public final class Profile {

    /** Идентификатор сети, совпадает с {@link Store#chainId}. */
    public final String id;
    /** Название для интерфейса. */
    public final String name;
    /** Ключи тегов в порядке сравнения и показа. */
    public final List<String> keys;
    /** Похож ли объект OSM на магазин этой сети. */
    public final Predicate<OsmPrimitive> matcher;
    /** Теги для новой точки. */
    public final Function<Store, Map<String, String>> createTags;
    /** Дополнительные предупреждения (может быть {@code null}). */
    public final BiFunction<Store, List<FieldDiff>, List<String>> warnings;

    /**
     * Полон ли источник. У вакансий Пятёрочки — нет: магазины без вакансий
     * в выгрузку не попадают, поэтому «нет в данных сети» по ним не считаем.
     */
    public boolean completeSource = true;

    /** Радиус поиска объекта в OSM; у источников с неточными координатами больше. */
    public double maxDistance = 100.0;

    /** Постоянная пометка о источнике (показывается в подробностях). */
    public String note;

    /** Профиль только для импорта из файла: в панели кнопки нет. */
    public boolean fileOnly;

    /** Искать объект по адресу, если по координатам рядом ничего не нашлось. */
    public boolean matchByAddress;

    /** У сети только адреса, координат нет: обратную сверку по расстоянию не делаем. */
    public boolean addressOnly;

    /** Группа для одного переключателя, например «Аптеки». */
    public String group;

    /** Помечает профиль как доступный только через файл. */
    public Profile fileOnly() {
        this.fileOnly = true;
        return this;
    }

    /** Помечает источник неполным (цепочка вызовов при создании профиля). */
    public Profile incompleteSource() {
        this.completeSource = false;
        return this;
    }

    /** Несколько сетей под одним переключателем. */
    public Profile inGroup(String groupName) {
        this.group = groupName;
        return this;
    }

    /** Радиус сверки для сетей с неточными координатами. */
    public Profile withRadius(double meters) {
        this.maxDistance = meters;
        return this;
    }

    /** Разрешить поиск по адресу, когда координаты не дали результата. */
    public Profile byAddress() {
        this.matchByAddress = true;
        return this;
    }

    /** Пометить сеть как «только адреса». */
    public Profile addressOnly() {
        this.addressOnly = true;
        return this;
    }

    /** Постоянная пометка о качестве источника. */
    public Profile withNote(String text) {
        this.note = text;
        return this;
    }

    public Profile(String id, String name, List<String> keys,
                   Predicate<OsmPrimitive> matcher,
                   Function<Store, Map<String, String>> createTags,
                   BiFunction<Store, List<FieldDiff>, List<String>> warnings) {
        this.id = id;
        this.name = name;
        this.keys = keys;
        this.matcher = matcher;
        this.createTags = createTags;
        this.warnings = warnings;
    }

    public boolean matches(OsmPrimitive p) {
        return matcher.test(p);
    }

    public Map<String, String> createTags(Store store) {
        return createTags.apply(store);
    }

    public List<String> warnings(Store store, List<FieldDiff> diffs) {
        return warnings == null ? List.of() : warnings.apply(store, diffs);
    }
}
