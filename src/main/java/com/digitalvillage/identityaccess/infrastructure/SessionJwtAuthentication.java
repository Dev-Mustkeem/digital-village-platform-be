package com.digitalvillage.identityaccess.infrastructure;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.digitalvillage.identityaccess.application.GeographyReadPrincipal;
import com.digitalvillage.identityaccess.application.GeographyReadPrincipal.Kind;
import com.digitalvillage.identityaccess.application.GeographyReadPrincipal.Scope;
import org.springframework.core.convert.converter.Converter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

/** Resolves the current account, session and grants after signature verification. */
@Component
public final class SessionJwtAuthentication implements Converter<Jwt, AbstractAuthenticationToken> {

	private final JdbcTemplate jdbc;

	/** @param jdbc identity store access */
	public SessionJwtAuthentication(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Authenticates a signed JWT against current identity state in one database snapshot.
	 *
	 * @param jwt verified access token
	 * @return security authentication carrying effective geography read scopes
	 * @throws InvalidBearerTokenException if claims, account or session are invalid
	 */
	@Override
	public AbstractAuthenticationToken convert(Jwt jwt) {
		UUID account;
		UUID session;
		long version;
		try {
			account = UUID.fromString(jwt.getSubject());
			session = UUID.fromString(jwt.getClaimAsString("sid"));
			version = Long.parseLong(String.valueOf(jwt.getClaims().get("av")));
		}
		catch (IllegalArgumentException | NullPointerException invalidClaim) {
			throw new InvalidBearerTokenException("Invalid access token");
		}
		return jdbc.query("""
				SELECT g.scope_kind, COALESCE(g.state_id, g.district_id, g.taluka_id, g.village_id) AS anchor,
				       EXISTS (
				           SELECT 1 FROM access_grant creator
				           JOIN role_permission p ON p.role_code = creator.role_code
				           WHERE creator.account_id = a.id AND creator.role_code = 'super_admin'
				             AND creator.scope_kind = 'GLOBAL' AND p.permission_code = 'geography.create'
				       ) AS can_create_geography
				FROM account a
				JOIN auth_session s ON s.account_id = a.id AND s.id = ?
				LEFT JOIN access_grant g ON g.account_id = a.id AND EXISTS (
				    SELECT 1 FROM role_permission p
				    WHERE p.role_code = g.role_code AND p.permission_code = 'geography.read'
				)
				WHERE a.id = ? AND a.status = 'ACTIVE' AND NOT a.password_change_required
				  AND a.authorization_version = ? AND s.revoked_at IS NULL AND s.expires_at > statement_timestamp()
				""", rows -> {
					if (!rows.next()) {
						throw new InvalidBearerTokenException("Invalid access token");
					}
					var authorities = rows.getBoolean("can_create_geography")
							? List.of(new SimpleGrantedAuthority("geography.create")) : List.<SimpleGrantedAuthority>of();
					List<Scope> scopes = new ArrayList<>();
					do {
						String kind = rows.getString("scope_kind");
						if (kind != null) {
							scopes.add(new Scope(Kind.valueOf(kind), rows.getObject("anchor", UUID.class)));
						}
					} while (rows.next());
					var principal = new GeographyReadPrincipal(account, List.copyOf(scopes));
					return UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
				}, session, account, version);
	}
}
