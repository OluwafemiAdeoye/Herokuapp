package com.framework.selenium.driver;

import com.framework.selenium.config.ConfigManager;
import com.framework.selenium.constants.FrameworkConstants;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.edge.EdgeDriver;
import org.openqa.selenium.edge.EdgeOptions;
import org.openqa.selenium.firefox.FirefoxDriver;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.firefox.FirefoxProfile;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.safari.SafariDriver;
import org.openqa.selenium.safari.SafariOptions;

import java.net.MalformedURLException;
import java.net.URL;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * Creates WebDriver instances based on configuration.
 * Supports local execution and remote execution on cloud platforms
 * (BrowserStack, SauceLabs, LambdaTest).
 *
 * <h3>Execution modes</h3>
 * <ul>
 *   <li><b>Local (default):</b> {@code mvn clean test} — uses local browser</li>
 *   <li><b>Local + cloud:</b> {@code mvn clean test -Denv=lambdatest -DLT_USERNAME=... -DLT_ACCESS_KEY=...}</li>
 *   <li><b>Pipeline + cloud:</b> configured in bitbucket-pipelines.yml / GitHub Actions with env vars</li>
 * </ul>
 *
 * The {@code -Denv=lambdatest} flag loads {@code config-lambdatest.properties} which sets
 * {@code execution.mode=lambdatest}. Credentials are resolved in this order:
 * <ol>
 *   <li>Platform-specific system properties ({@code -DLT_USERNAME}, {@code -DBROWSERSTACK_USERNAME})</li>
 *   <li>Platform-specific environment variables ({@code LT_USERNAME}, {@code BROWSERSTACK_USERNAME})</li>
 *   <li>Generic config properties ({@code lambdatest.username}, {@code browserstack.username})</li>
 * </ol>
 *
 * Build numbers for cloud platforms are auto-incremented via {@code -DBUILD_NUMBER=$BITBUCKET_BUILD_NUMBER}
 * or fall back to a timestamp when running locally.
 */
public final class DriverFactory {

    private static final Logger log = LogManager.getLogger(DriverFactory.class);

    private DriverFactory() {
    }

    public static WebDriver createDriver() {
        String executionMode = ConfigManager.get("execution.mode", "local").toLowerCase();
        String browser = ConfigManager.get("browser", "chrome");
        boolean headless = ConfigManager.getBoolean("headless", false);
        long implicitWait = ConfigManager.getInt("implicit.wait.seconds", 10);
        long pageLoadTimeout = ConfigManager.getInt("page.load.timeout.seconds", 30);
        long scriptTimeout = ConfigManager.getInt("script.timeout.seconds", 30);

        WebDriver driver = switch (executionMode) {
            case "browserstack" -> createBrowserStackDriver(browser);
            case "saucelabs" -> createSauceLabsDriver(browser);
            case "lambdatest" -> createLambdaTestDriver(browser);
            default -> createLocalDriver(browser, headless);
        };

        driver.manage().timeouts().implicitlyWait(Duration.ofSeconds(implicitWait));
        driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(pageLoadTimeout));
        driver.manage().timeouts().scriptTimeout(Duration.ofSeconds(scriptTimeout));

        // Window sizing: maximize or set custom dimensions
        if (ConfigManager.getBoolean("window.maximize", true)) {
            driver.manage().window().maximize();
        } else {
            int width = ConfigManager.getInt("window.width", 1920);
            int height = ConfigManager.getInt("window.height", 1080);
            driver.manage().window().setSize(new org.openqa.selenium.Dimension(width, height));
        }

        log.info("Driver created — mode: {}, browser: {}", executionMode, browser);
        return driver;
    }

    // ---- Build name helper ----

    /**
     * Returns a build name that includes the CI build number when available.
     * Falls back to a timestamp for local runs.
     * <p>
     * Pipeline usage: pass {@code -DBUILD_NUMBER=$BITBUCKET_BUILD_NUMBER} so each
     * cloud run gets a unique, auto-incrementing build name.
     *
     * @param platformPrefix e.g. "LambdaTest", "BrowserStack", "SauceLabs"
     * @return formatted build name like "LambdaTest Build #42" or "LambdaTest Build #local-20260214-103045"
     */
    private static String buildName(String platformPrefix) {
        String buildNumber = resolveCredential("BUILD_NUMBER", "build.number");
        if (buildNumber == null || buildNumber.isBlank()) {
            buildNumber = "local-" + LocalDateTime.now()
                    .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        }
        return platformPrefix + " Build #" + buildNumber;
    }

    // ---- Credential resolution helpers ----

    /**
     * Resolves a value by checking:
     * <ol>
     *   <li>System property ({@code -Dkey=value})</li>
     *   <li>Environment variable ({@code export KEY=value})</li>
     *   <li>Config property from properties files</li>
     * </ol>
     *
     * @param envOrSysPropKey the system property / environment variable name (e.g. "LT_USERNAME")
     * @param configKey       the config.properties key (e.g. "lambdatest.username")
     * @return resolved value, or {@code null} if not found anywhere
     */
    private static String resolveCredential(String envOrSysPropKey, String configKey) {
        // 1. System property (-Dkey=value)
        String value = System.getProperty(envOrSysPropKey);
        if (value != null && !value.isBlank()) {
            return value;
        }
        // 2. Environment variable
        value = System.getenv(envOrSysPropKey);
        if (value != null && !value.isBlank()) {
            return value;
        }
        // 3. Config property
        return ConfigManager.get(configKey);
    }

    // ---- Local drivers ----

    private static WebDriver createLocalDriver(String browser, boolean headless) {
        return switch (BrowserType.fromString(browser)) {
            case CHROME -> createChromeDriver(headless);
            case FIREFOX -> createFirefoxDriver(headless);
            case EDGE -> createEdgeDriver(headless);
            case SAFARI -> createSafariDriver();
        };
    }

    private static WebDriver createChromeDriver(boolean headless) {
        ChromeOptions options = new ChromeOptions();
        if (headless) {
            options.addArguments("--headless=new");
        }
        options.addArguments("--no-sandbox", "--disable-dev-shm-usage");

        String downloadDir = Path.of(ConfigManager.get("download.dir",
                FrameworkConstants.DOWNLOADS_DIR)).toAbsolutePath().toString();
        Map<String, Object> prefs = new HashMap<>();
        prefs.put("download.default_directory", downloadDir);
        prefs.put("download.prompt_for_download", false);
        prefs.put("plugins.always_open_pdf_externally", true);
        options.setExperimentalOption("prefs", prefs);

        return new ChromeDriver(options);
    }

    private static WebDriver createFirefoxDriver(boolean headless) {
        FirefoxOptions options = new FirefoxOptions();
        if (headless) {
            options.addArguments("-headless");
        }

        String downloadDir = Path.of(ConfigManager.get("download.dir",
                FrameworkConstants.DOWNLOADS_DIR)).toAbsolutePath().toString();
        FirefoxProfile profile = new FirefoxProfile();
        profile.setPreference("browser.download.folderList", 2);
        profile.setPreference("browser.download.dir", downloadDir);
        profile.setPreference("browser.helperApps.neverAsk.saveToDisk",
                "application/pdf,application/octet-stream,text/csv,application/zip");
        options.setProfile(profile);

        return new FirefoxDriver(options);
    }

    private static WebDriver createEdgeDriver(boolean headless) {
        EdgeOptions options = new EdgeOptions();
        if (headless) {
            options.addArguments("--headless=new");
        }

        String downloadDir = Path.of(ConfigManager.get("download.dir",
                FrameworkConstants.DOWNLOADS_DIR)).toAbsolutePath().toString();
        Map<String, Object> prefs = new HashMap<>();
        prefs.put("download.default_directory", downloadDir);
        prefs.put("download.prompt_for_download", false);
        options.setExperimentalOption("prefs", prefs);

        return new EdgeDriver(options);
    }

    private static WebDriver createSafariDriver() {
        return new SafariDriver(new SafariOptions());
    }

    // ---- Cloud platform drivers ----

    private static WebDriver createBrowserStackDriver(String browser) {
        String username = resolveCredential("BROWSERSTACK_USERNAME", "browserstack.username");
        String accessKey = resolveCredential("BROWSERSTACK_ACCESS_KEY", "browserstack.access.key");
        String hubUrl = String.format("https://%s:%s@hub-cloud.browserstack.com/wd/hub",
                username, accessKey);

        MutableCapabilities capabilities = getCloudBrowserOptions(browser);

        Map<String, Object> bstackOptions = new HashMap<>();
        bstackOptions.put("os", ConfigManager.get("browserstack.os", "Windows"));
        bstackOptions.put("osVersion", ConfigManager.get("browserstack.os.version", "11"));
        bstackOptions.put("browserVersion", ConfigManager.get("browserstack.browser.version", "latest"));
        bstackOptions.put("projectName", ConfigManager.get("app.name", "Selenium Framework"));
        bstackOptions.put("buildName", buildName("BrowserStack"));
        bstackOptions.put("sessionName", Thread.currentThread().getName());
        bstackOptions.put("local", ConfigManager.get("browserstack.local", "false"));
        capabilities.setCapability("bstack:options", bstackOptions);

        return createRemoteDriver(hubUrl, capabilities);
    }

    private static WebDriver createSauceLabsDriver(String browser) {
        String username = resolveCredential("SAUCELABS_USERNAME", "saucelabs.username");
        String accessKey = resolveCredential("SAUCELABS_ACCESS_KEY", "saucelabs.access.key");
        String dataCenter = ConfigManager.get("saucelabs.datacenter", "us-west-1");
        String hubUrl = String.format("https://%s:%s@ondemand.%s.saucelabs.com:443/wd/hub",
                username, accessKey, dataCenter);

        MutableCapabilities capabilities = getCloudBrowserOptions(browser);

        Map<String, Object> sauceOptions = new HashMap<>();
        sauceOptions.put("build", buildName("SauceLabs"));
        sauceOptions.put("name", Thread.currentThread().getName());
        sauceOptions.put("platformName", ConfigManager.get("saucelabs.platform", "Windows 11"));
        sauceOptions.put("browserVersion", ConfigManager.get("saucelabs.browser.version", "latest"));
        capabilities.setCapability("sauce:options", sauceOptions);

        return createRemoteDriver(hubUrl, capabilities);
    }

    private static WebDriver createLambdaTestDriver(String browser) {
        String username = resolveCredential("LT_USERNAME", "lambdatest.username");
        String accessKey = resolveCredential("LT_ACCESS_KEY", "lambdatest.access.key");
        String hubUrl = String.format("https://%s:%s@hub.lambdatest.com/wd/hub",
                username, accessKey);

        MutableCapabilities capabilities = getCloudBrowserOptions(browser);

        Map<String, Object> ltOptions = new HashMap<>();
        ltOptions.put("build", buildName("LambdaTest"));
        ltOptions.put("name", Thread.currentThread().getName());
        ltOptions.put("platformName", ConfigManager.get("lambdatest.platform", "Windows 11"));
        ltOptions.put("browserVersion", ConfigManager.get("lambdatest.browser.version", "latest"));
        ltOptions.put("w3c", true);
        ltOptions.put("visual", true);
        ltOptions.put("video", true);
        ltOptions.put("console", true);
        ltOptions.put("network", true);
        capabilities.setCapability("LT:Options", ltOptions);

        return createRemoteDriver(hubUrl, capabilities);
    }

    /**
     * Returns browser options suitable for cloud platforms.
     * Cloud drivers don't need local download prefs or headless flags —
     * those are controlled by the platform.
     */
    private static MutableCapabilities getCloudBrowserOptions(String browser) {
        return switch (BrowserType.fromString(browser)) {
            case CHROME -> new ChromeOptions();
            case FIREFOX -> new FirefoxOptions();
            case EDGE -> new EdgeOptions();
            case SAFARI -> new SafariOptions();
        };
    }

    private static WebDriver createRemoteDriver(String hubUrl, MutableCapabilities capabilities) {
        try {
            log.info("Connecting to remote hub: {}", hubUrl.replaceAll(":[^:@]+@", ":***@"));
            return new RemoteWebDriver(new URL(hubUrl), capabilities);
        } catch (MalformedURLException e) {
            throw new RuntimeException("Invalid remote hub URL: " + hubUrl, e);
        }
    }
}
