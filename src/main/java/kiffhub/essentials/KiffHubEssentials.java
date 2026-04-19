package kiffhub.essentials;
import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class KiffHubEssentials implements ModInitializer {
	public static final String MOD_ID = "kiffhub-essentials";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		LOGGER.info("KiffHub Essentials initialized");

		VoteCommand.register();
		TpaCommand.register();
	}
}