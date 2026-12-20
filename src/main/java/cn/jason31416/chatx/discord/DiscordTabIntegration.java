package cn.jason31416.chatx.discord;

import cn.jason31416.chatx.util.Logger;
import com.velocitypowered.api.proxy.Player;
import io.github.miniplaceholders.api.MiniPlaceholders;
import me.neznamy.tab.api.TabAPI;
import me.neznamy.tab.api.TabPlayer;
import me.neznamy.tab.api.tablist.SortingManager;
import me.neznamy.tab.api.tablist.TabListFormatManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import javax.annotation.Nonnull;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Only loaded when the optional TAB plugin is present. */
final class DiscordTabIntegration {
    // Preserve formatting-only output at the end of a TAB field during legacy serialization.
    private static final String DUMMY_CHAR = "\uFFFF";
    private static final LegacyComponentSerializer LEGACY_SERIALIZER = LegacyComponentSerializer.builder()
            .character('§')
            .hexColors()
            .build();
    private static final AtomicBoolean EXACT_FORMAT_WARNING_LOGGED = new AtomicBoolean();
    private static volatile Method getTabFormatMethod;
    private static volatile Method toAdventureMethod;

    private DiscordTabIntegration() {}

    @Nonnull
    static DiscordTabValues values(@Nonnull Player player) {
        TabAPI api = TabAPI.getInstance();
        UUID uuid = player.getUniqueId();
        TabPlayer tabPlayer = api.getPlayer(uuid);
        if(tabPlayer == null || !tabPlayer.isLoaded()) return DiscordTabValues.EMPTY;

        TabListFormatManager format = api.getTabListFormatManager();
        SortingManager sorting = api.getSortingManager();
        String prefix = "";
        String name = player.getUsername();
        String suffix = "";
        String originalPrefix = "";
        String originalName = name;
        String originalSuffix = "";
        String formattedName = exactFormat(format, tabPlayer);
        boolean exactFormat = formattedName != null;
        if(format != null && !exactFormat){
            originalPrefix = value(format.getOriginalReplacedPrefix(tabPlayer));
            originalName = value(format.getOriginalReplacedName(tabPlayer));
            if(originalName.isBlank()) originalName = name;
            originalSuffix = value(format.getOriginalReplacedSuffix(tabPlayer));
            prefix = applied(format.getCustomPrefix(tabPlayer), originalPrefix);
            name = applied(format.getCustomName(tabPlayer), originalName);
            suffix = applied(format.getCustomSuffix(tabPlayer), originalSuffix);
            try{
                TagResolver resolver = MiniPlaceholders.audienceGlobalPlaceholders();
                String resolvedPrefix = resolved(player, resolver, "<tab:tabprefix>");
                String resolvedName = resolved(player, resolver, "<tab:customtabname>");
                String resolvedSuffix = resolved(player, resolver, "<tab:tabsuffix>");
                if(!resolvedName.isBlank() && !resolvedName.contains("<tab:")){
                    prefix = resolvedPrefix;
                    name = resolvedName;
                    suffix = resolvedSuffix;
                }
            }catch (RuntimeException | LinkageError ignored){
                // MiniPlaceholders is optional. Keep the TAB API values as fallback.
            }
        }
        String sortKey = "";
        if(sorting != null){
            sortKey = value(applied(sorting.getForcedTeamName(tabPlayer), sorting.getOriginalTeamName(tabPlayer)));
        }
        return new DiscordTabValues(prefix, name, suffix, value(tabPlayer.getGroup()), sortKey, value(tabPlayer.getWorld()),
                originalPrefix, originalName, originalSuffix, value(formattedName), exactFormat);
    }

    private static String exactFormat(TabListFormatManager format, TabPlayer tabPlayer) {
        if(format == null) return null;
        try{
            Method formatMethod = getTabFormatMethod;
            Method adventureMethod = toAdventureMethod;
            if(formatMethod == null || adventureMethod == null
                    || !formatMethod.getDeclaringClass().isInstance(format)
                    || !formatMethod.getParameterTypes()[0].isInstance(tabPlayer)){
                synchronized (DiscordTabIntegration.class){
                    formatMethod = findTabFormatMethod(format, tabPlayer);
                    adventureMethod = formatMethod.getReturnType().getMethod("toAdventure");
                    getTabFormatMethod = formatMethod;
                    toAdventureMethod = adventureMethod;
                }
            }
            // Discord has no TAB viewer, so resolve viewer-dependent fields as the listed player sees them.
            Object tabComponent = formatMethod.invoke(format, tabPlayer, tabPlayer);
            if(tabComponent == null) return null;
            Object adventure = adventureMethod.invoke(tabComponent);
            if(!(adventure instanceof Component component)){
                throw new IllegalStateException("TAB returned a non-Adventure tab format");
            }
            return LEGACY_SERIALIZER.serialize(component);
        }catch (ReflectiveOperationException | RuntimeException | LinkageError error){
            if(EXACT_FORMAT_WARNING_LOGGED.compareAndSet(false, true)){
                Throwable cause = error instanceof InvocationTargetException && error.getCause() != null
                        ? error.getCause() : error;
                String message = cause.getMessage();
                Logger.warn("Cannot read TAB's final player-list format; Discord player list uses the public TAB API fallback: "
                        + cause.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message));
            }
            return null;
        }
    }

    private static Method findTabFormatMethod(TabListFormatManager format, TabPlayer tabPlayer)
            throws NoSuchMethodException {
        for(Method candidate : format.getClass().getMethods()){
            Class<?>[] parameters = candidate.getParameterTypes();
            if(candidate.getName().equals("getTabFormat") && parameters.length == 2
                    && parameters[0].isInstance(tabPlayer) && parameters[1].isInstance(tabPlayer)){
                return candidate;
            }
        }
        throw new NoSuchMethodException(format.getClass().getName()
                + ".getTabFormat(" + tabPlayer.getClass().getName() + ", " + tabPlayer.getClass().getName() + ")");
    }

    private static String applied(String custom, String original) {
        return custom == null ? original : custom;
    }

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static String resolved(Player player, TagResolver resolver, String placeholder) {
        Component component = MiniMessage.miniMessage().deserialize(placeholder + DUMMY_CHAR, player, resolver);
        String value = LEGACY_SERIALIZER.serialize(component);
        return value.endsWith(DUMMY_CHAR) ? value.substring(0, value.length() - DUMMY_CHAR.length()) : value;
    }

}
