package com.lackothy.russet.video;

import mcopt.metal.shade.Shade;
import mcopt.metal.shade.ShadeConfig;
import mcopt.metal.shade.ShadeLang;
import mcopt.metal.shade.ShadeLive;
import mcopt.metal.shade.ShadeOption;
import mcopt.metal.shade.ShadeOptions;
import mcopt.metal.shade.ShadeSettings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;

public final class ShaderRows {

    private static final Component RELOADS = Component.literal(
        "Applying it reloads the game's resources, as changing resource packs does.").withStyle(ChatFormatting.GRAY);

    private static Boolean switchTo;
    private static boolean reload, changed;

    private ShaderRows() {
    }

    static List<Pages.Section> sections(Predicate<Values> on) {
        List<Pages.Section> sections = new ArrayList<>();
        for (ShadeOptions.Page page : ShadeOptions.PAGES) {
            if (!shown(page)) {
                continue;
            }
            String title = page.title();
            List<Row> rows = new ArrayList<>();
            for (Object item : page.items()) {
                if (item instanceof String[] heading) {
                    if (!rows.isEmpty()) {
                        sections.add(new Pages.Section(title, rows));
                        rows = new ArrayList<>();
                    }
                    title = page.title() + ": " + ShadeLang.t(heading[0], heading[1]);
                } else if (item instanceof ShadeOption option) {
                    rows.add(row(option, on));
                }
            }
            if (!rows.isEmpty()) {
                sections.add(new Pages.Section(title, rows));
            }
        }
        return sections;
    }

    private static boolean shown(ShadeOptions.Page page) {
        return switch (page.en()) {
            case "God rays" -> false;
            case "Nether and End" -> !ShadeConfig.SOFT_DIMS;
            default -> true;
        };
    }

    static Row preset(Predicate<Values> on) {
        return row(ShadeOptions.PRESET, on);
    }

    static void switchTo(boolean on) {
        switchTo = on;
    }

    private static Row row(ShadeOption option, Predicate<Values> on) {
        String tip = option.tip();
        Component note = switch (option.needs()) {
            case 1 -> RELOADS;
            case 2 -> Row.RESTART;
            default -> null;
        };
        Component description = tip == null ? note : note == null ? Component.literal(tip)
            : Component.literal(tip + "\n\n").append(note);
        Control control = switch (option.kind) {
            case TOGGLE -> new Control.Check(() -> option.pos() == 1, value -> set(option, value ? 1 : 0), option.defaultPos() == 1);
            case CHOICE -> new Control.Cycle<>(() -> IntStream.rangeClosed(option.min(), option.max()).boxed().toList(), option::pos,
                value -> set(option, value), value -> Component.literal(option.valueText(value)), option.defaultPos());
            case SLIDER -> new Control.Slider<>(option.max() - option.min(), option::pos, value -> set(option, value),
                value -> value - option.min(), step -> step + option.min(), value -> Component.literal(option.valueText(value)),
                option.defaultPos());
        };
        return new Row.Mod(Component.literal(option.name()), description, option.key, control, on);
    }

    private static void set(ShadeOption option, int position) {
        option.set(position);
        changed = true;
        reload |= option.needs() == 1;
    }

    public static void applied() {
        Boolean on = switchTo;
        boolean read = reload, save = changed;
        switchTo = null;
        reload = changed = false;
        if (!Shade.INSTALLED) {
            return;
        }
        if (save) {
            ShadeSettings.save(Minecraft.getInstance().gameDirectory.toPath());
        }
        if (read) {
            Shade.reread();
        }
        if (on != null) {
            ShadeLive.set(on);
        }
        if (read) {
            ShadeLive.reload();
        }
    }
}
