using System.Security.Claims;
using System.Text;
using Microsoft.AspNetCore.Authentication.JwtBearer;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Options;
using Microsoft.IdentityModel.JsonWebTokens;
using Microsoft.IdentityModel.Tokens;
using StudentLens.Server.Data;

namespace StudentLens.Server.Auth;

public class JwtOptions
{
    public const string Section = "Jwt";

    /// <summary>Signing key, at least 32 characters. Set JWT_KEY in .env.</summary>
    public string Key { get; set; } = "";
    public string Issuer { get; set; } = "studentlens";
    public string Audience { get; set; } = "studentlens-app";
    /// <summary>
    /// Long, so a login never runs out in the middle of a lecture (30 days).
    /// Logging out cancels a token at once (see AuthToken).
    /// </summary>
    public int LifetimeMinutes { get; set; } = 30 * 24 * 60;
}

public record IssuedToken(string Token, Guid Jti, DateTime ExpiresAt);

public class TokenIssuer(IOptions<JwtOptions> options)
{
    public IssuedToken Issue(int teacherId)
    {
        var o = options.Value;
        if (o.Key.Length < 32)
            throw new InvalidOperationException("Jwt:Key must be at least 32 characters. Set JWT_KEY in .env.");

        var jti = Guid.NewGuid();
        var now = DateTime.UtcNow;
        var expires = now.AddMinutes(o.LifetimeMinutes);
        var token = new JsonWebTokenHandler().CreateToken(new SecurityTokenDescriptor
        {
            Subject = new ClaimsIdentity([
                new Claim(JwtRegisteredClaimNames.Sub, teacherId.ToString()),
                new Claim(JwtRegisteredClaimNames.Jti, jti.ToString()),
            ]),
            Issuer = o.Issuer,
            Audience = o.Audience,
            IssuedAt = now,
            NotBefore = now,
            Expires = expires,
            SigningCredentials = new SigningCredentials(
                new SymmetricSecurityKey(Encoding.UTF8.GetBytes(o.Key)), SecurityAlgorithms.HmacSha256),
        });
        return new IssuedToken(token, jti, expires);
    }
}

/// <summary>Checks the token's signature, issuer, audience and expiry – and that it hasn't been logged out.</summary>
public class ConfigureJwtBearer(IOptions<JwtOptions> jwt) : IConfigureNamedOptions<JwtBearerOptions>
{
    public void Configure(string? name, JwtBearerOptions o)
    {
        if (name != JwtBearerDefaults.AuthenticationScheme) return;

        var j = jwt.Value;
        o.MapInboundClaims = false;
        o.TokenValidationParameters = new TokenValidationParameters
        {
            ValidateIssuer = true,
            ValidIssuer = j.Issuer,
            ValidateAudience = true,
            ValidAudience = j.Audience,
            ValidateLifetime = true,
            RequireExpirationTime = true,
            ClockSkew = TimeSpan.Zero,
            ValidateIssuerSigningKey = true,
            ValidAlgorithms = [SecurityAlgorithms.HmacSha256],
            IssuerSigningKey = j.Key.Length >= 32 ? new SymmetricSecurityKey(Encoding.UTF8.GetBytes(j.Key)) : null,
        };
        o.Events = new JwtBearerEvents
        {
            OnTokenValidated = async ctx =>
            {
                var jti = (ctx.SecurityToken as JsonWebToken)?.Id;
                var db = ctx.HttpContext.RequestServices.GetRequiredService<AppDbContext>();
                var now = DateTime.UtcNow;
                if (!Guid.TryParse(jti, out var id) ||
                    !await db.AuthTokens.AnyAsync(t => t.Jti == id && t.ExpiresAt > now, ctx.HttpContext.RequestAborted))
                    ctx.Fail("Token is not active.");
            },
        };
    }

    public void Configure(JwtBearerOptions options) => Configure(Options.DefaultName, options);
}

public static class ClaimsPrincipalExtensions
{
    public static int TeacherId(this ClaimsPrincipal user) =>
        int.Parse(user.FindFirstValue(JwtRegisteredClaimNames.Sub) ?? throw new InvalidOperationException("No teacher id"));

    public static Guid TokenId(this ClaimsPrincipal user) =>
        Guid.Parse(user.FindFirstValue(JwtRegisteredClaimNames.Jti) ?? throw new InvalidOperationException("No token id"));
}
