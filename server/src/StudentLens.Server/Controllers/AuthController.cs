using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Identity;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.RateLimiting;
using Microsoft.EntityFrameworkCore;
using StudentLens.Server.Auth;
using StudentLens.Server.Contracts;
using StudentLens.Server.Data;

namespace StudentLens.Server.Controllers;

[ApiController]
[Route("auth")]
public class AuthController(AppDbContext db, IPasswordHasher<Teacher> hasher, TokenIssuer issuer) : ControllerBase
{
    // Compared against when the username doesn't exist, so a wrong username takes as long as a wrong password
    private static readonly string DummyHash = new PasswordHasher<Teacher>().HashPassword(new Teacher(), Guid.NewGuid().ToString());

    /// <summary>200 with a token, 400 when a field is missing, 401 for a wrong username or password.</summary>
    [HttpPost("login")]
    [AllowAnonymous]
    [EnableRateLimiting(Program.LoginRateLimit)]
    public async Task<ActionResult<LoginResponse>> Login(LoginRequest request, CancellationToken ct)
    {
        var errors = new Dictionary<string, string[]>();
        var username = request.Username?.Trim().ToLowerInvariant();
        if (string.IsNullOrEmpty(username)) errors["username"] = ["Required."];
        if (string.IsNullOrEmpty(request.Password)) errors["password"] = ["Required."];
        if (errors.Count > 0) return ValidationProblem(new ValidationProblemDetails(errors));

        var teacher = await db.Teachers.FirstOrDefaultAsync(t => t.Username == username, ct);
        var result = hasher.VerifyHashedPassword(teacher ?? new Teacher(), teacher?.PasswordHash ?? DummyHash, request.Password!);
        if (teacher is null || result == PasswordVerificationResult.Failed)
            return Unauthorized(new ProblemDetails { Title = "Wrong username or password." });

        var issued = issuer.Issue(teacher.Id);
        db.AuthTokens.Add(new AuthToken { TeacherId = teacher.Id, Jti = issued.Jti, ExpiresAt = issued.ExpiresAt });
        // Expired tokens are no longer useful; tidy them up now and then
        await db.AuthTokens.Where(t => t.TeacherId == teacher.Id && t.ExpiresAt < DateTime.UtcNow).ExecuteDeleteAsync(ct);
        await db.SaveChangesAsync(ct);

        return new LoginResponse(issued.Token, issued.ExpiresAt, ToDto(teacher));
    }

    [HttpGet("me")]
    [Authorize]
    public async Task<ActionResult<TeacherDto>> Me(CancellationToken ct)
    {
        var teacher = await db.Teachers.FindAsync([User.TeacherId()], ct);
        return teacher is null ? Unauthorized() : ToDto(teacher);
    }

    /// <summary>Cancels this token at once. The phone should also delete its downloaded students.</summary>
    [HttpPost("logout")]
    [Authorize]
    public async Task<IActionResult> Logout(CancellationToken ct)
    {
        var jti = User.TokenId();
        await db.AuthTokens.Where(t => t.Jti == jti).ExecuteDeleteAsync(ct);
        return NoContent();
    }

    internal static TeacherDto ToDto(Teacher t) => new(t.Username, t.DisplayName, t.IsAdmin);
}
