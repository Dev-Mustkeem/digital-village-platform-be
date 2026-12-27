package com.digitalvillage.operations;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.digitalvillage.DigitalVillageApplication;
import com.digitalvillage.geography.application.SatnavariProvisioningTargets;
import com.digitalvillage.identityaccess.application.AdministratorProvisioning;
import com.digitalvillage.identityaccess.application.AdministratorProvisioning.ScopedAdmin;
import com.digitalvillage.identityaccess.application.GeographyReadPrincipal.Kind;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** Runs explicit non-HTTP deployment operations with passwords supplied through standard input. */
public final class IdentityOperatorCommand {
	/** Prevents creating command instances. */
	private IdentityOperatorCommand() {}

	/**
	 * @param args deployment operation, audit reference, and bootstrap email where applicable
	 * @throws IOException if secret input fails
	 * @throws IllegalArgumentException if arguments or secret input are invalid
	 */
	public static void run(String[] args) throws IOException {
		boolean bootstrap = "identity-bootstrap".equals(args[0]);
		if (args.length != (bootstrap ? 3 : 2) || !args[1].matches("[A-Za-z0-9._:@/-]{3,128}")) {
			throw new IllegalArgumentException("Supply an operator audit reference and, for bootstrap, the approved email");
		}
		var passwords = new ArrayList<char[]>();
		try (var context = new SpringApplicationBuilder(DigitalVillageApplication.class)
				.web(WebApplicationType.NONE).run()) {
			var provisioning = context.getBean(AdministratorProvisioning.class);
			var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
			if (bootstrap) {
				passwords.add(readPassword(input, args[2]));
				provisioning.bootstrap(args[2], CharBuffer.wrap(passwords.getFirst()), args[1]);
				System.out.println("First global administrator provisioned. Password change required.");
				return;
			}
			var targets = context.getBean(SatnavariProvisioningTargets.class).resolve();
			var kinds = List.of(Kind.STATE, Kind.DISTRICT, Kind.TALUKA, Kind.VILLAGE);
			var admins = new ArrayList<ScopedAdmin>();
			for (int index = 0; index < targets.size(); index++) {
				var target = targets.get(index);
				char[] password = readPassword(input, target.email());
				passwords.add(password);
				admins.add(new ScopedAdmin(target.email(), CharBuffer.wrap(password), kinds.get(index), target.id()));
			}
			provisioning.provision(admins, args[1]);
			System.out.println("Four scoped administrators provisioned. Password changes required.");
		}
		finally {
			passwords.forEach(password -> Arrays.fill(password, '\0'));
		}
	}

	/** @param input protected input stream when no console is attached
	 * @param email account whose password is requested
	 * @return supplied password
	 * @throws IOException if input ends before the password is supplied
	 */
	private static char[] readPassword(BufferedReader input, String email) throws IOException {
		var console = System.console();
		if (console != null) {
			char[] password = console.readPassword("Temporary password for %s: ", email);
			if (password != null) {
				return password;
			}
		}
		else {
			String line = input.readLine();
			if (line != null) {
				return line.toCharArray();
			}
		}
		throw new IOException("Initial password input is missing");
	}
}
