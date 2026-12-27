package com.digitalvillage.architecture;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Enforces that domain modules do not import another module's internal types.
 */
class ModuleBoundaryTest {

	private static final Set<String> DOMAIN_MODULES = Set.of(
			"identityaccess",
			"geography",
			"provider",
			"servicecatalog",
			"serviceassignment",
			"asset",
			"kpi",
			"citizen",
			"appointment",
			"grievance",
			"sla",
			"notification",
			"reporting",
			"audit");

	private static final Pattern IMPORT_PATTERN =
			Pattern.compile("^\\s*import\\s+(?:static\\s+)?com\\.digitalvillage\\.([a-z]+)\\.([^;]+);",
					Pattern.MULTILINE);

	/**
	 * Scans source imports and rejects direct domain-module coupling.
	 *
	 * @throws IOException when application sources cannot be read
	 */
	@Test
	void domainModulesDoNotImportOtherDomainModules() throws IOException {
		Path sourceRoot = Path.of(System.getProperty("user.dir"), "src", "main", "java", "com", "digitalvillage");
		try (Stream<Path> files = Files.walk(sourceRoot)) {
			files.filter(path -> path.toString().endsWith(".java"))
					.forEach(this::verifySourceFile);
		}
	}

	/**
	 * Checks imports for one Java source file.
	 *
	 * @param sourceFile Java source file to inspect
	 * @throws IllegalStateException when the source file cannot be read
	 */
	private void verifySourceFile(Path sourceFile) {
		Path relativePath = Path.of(System.getProperty("user.dir"), "src", "main", "java", "com", "digitalvillage")
				.relativize(sourceFile);
		if (relativePath.getNameCount() < 2) {
			return;
		}
		String owningModule = relativePath.getName(0).toString();
		if (!DOMAIN_MODULES.contains(owningModule)) {
			return;
		}
		try {
			Matcher matcher = IMPORT_PATTERN.matcher(Files.readString(sourceFile));
			while (matcher.find()) {
				String importedModule = matcher.group(1);
				boolean publishedReadContract = owningModule.equals("geography") && importedModule.equals("identityaccess")
						&& matcher.group(2).matches("application\\.GeographyReadPrincipal(?:\\.(?:Scope|Kind))?");
				if (DOMAIN_MODULES.contains(importedModule) && !owningModule.equals(importedModule)
						&& !publishedReadContract) {
					fail("Module %s imports module %s in %s"
							.formatted(owningModule, importedModule, relativePath));
				}
			}
		}
		catch (IOException exception) {
			throw new IllegalStateException("Cannot inspect " + sourceFile, exception);
		}
	}

}
