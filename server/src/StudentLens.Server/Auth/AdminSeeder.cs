using Microsoft.AspNetCore.Identity;
using Microsoft.EntityFrameworkCore;
using StudentLens.Server.Contracts;
using StudentLens.Server.Data;

namespace StudentLens.Server.Auth;

/// <summary>
/// Creates the first admin account from Admin:Username / Admin:Password
/// (ADMIN_USERNAME / ADMIN_PASSWORD in .env) when there are no teachers yet.
/// That admin then creates the other teachers (POST /teachers).
/// </summary>
public static class AdminSeeder
{
    public static async Task SeedAsync(AppDbContext db, IPasswordHasher<Teacher> hasher, IConfiguration config, ILogger logger)
    {
        var username = config["Admin:Username"]?.Trim().ToLowerInvariant();
        var password = config["Admin:Password"];
        if (string.IsNullOrEmpty(username) || string.IsNullOrEmpty(password)) return;
        if (await db.Teachers.AnyAsync()) return;

        if (!Rules.IsValidUsername(username) || password.Length < Rules.MinPasswordLength)
        {
            logger.LogError("Admin account not created: ADMIN_USERNAME must be 3–64 lower-case letters/digits/._- " +
                "and ADMIN_PASSWORD at least {Min} characters.", Rules.MinPasswordLength);
            return;
        }

        var admin = new Teacher { Username = username, DisplayName = "Administrator", IsAdmin = true };
        admin.PasswordHash = hasher.HashPassword(admin, password);
        db.Teachers.Add(admin);
        await db.SaveChangesAsync();
        logger.LogInformation("Created admin account '{Username}'.", username);
    }
}
