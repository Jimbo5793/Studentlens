using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Identity;
using Microsoft.AspNetCore.Mvc;
using Microsoft.EntityFrameworkCore;
using StudentLens.Server.Auth;
using StudentLens.Server.Contracts;
using StudentLens.Server.Data;

namespace StudentLens.Server.Controllers;

/// <summary>Teacher accounts. Only admins may list or create them; there is no sign-up.</summary>
[ApiController]
[Route("teachers")]
[Authorize]
public class TeachersController(AppDbContext db, IPasswordHasher<Teacher> hasher) : ControllerBase
{
    [HttpGet]
    public async Task<ActionResult<List<TeacherDto>>> List(CancellationToken ct)
    {
        if (!await IsAdmin(ct)) return Forbid();
        return await db.Teachers.OrderBy(t => t.Username)
            .Select(t => new TeacherDto(t.Username, t.DisplayName, t.IsAdmin)).ToListAsync(ct);
    }

    /// <summary>201 with the new teacher, 400 naming each wrong field, 403 for non-admins, 409 when the username is taken.</summary>
    [HttpPost]
    public async Task<ActionResult<TeacherDto>> Create(CreateTeacherRequest request, CancellationToken ct)
    {
        if (!await IsAdmin(ct)) return Forbid();

        var username = request.Username?.Trim().ToLowerInvariant();
        var displayName = request.DisplayName?.Trim();
        var errors = new Dictionary<string, string[]>();
        if (!Rules.IsValidUsername(username)) errors["username"] = ["3–64 characters: lower-case letters, digits, '.', '_' or '-'."];
        if (string.IsNullOrEmpty(displayName) || displayName.Length > 100) errors["displayName"] = ["Required, at most 100 characters."];
        if (request.Password is null || request.Password.Length < Rules.MinPasswordLength)
            errors["password"] = [$"At least {Rules.MinPasswordLength} characters."];
        if (errors.Count > 0) return ValidationProblem(new ValidationProblemDetails(errors));

        if (await db.Teachers.AnyAsync(t => t.Username == username, ct))
            return Conflict(new ProblemDetails { Title = "That username is taken." });

        var teacher = new Teacher { Username = username!, DisplayName = displayName!, IsAdmin = request.IsAdmin };
        teacher.PasswordHash = hasher.HashPassword(teacher, request.Password!);
        db.Teachers.Add(teacher);
        await db.SaveChangesAsync(ct);
        return StatusCode(StatusCodes.Status201Created, AuthController.ToDto(teacher));
    }

    private async Task<bool> IsAdmin(CancellationToken ct)
    {
        var id = User.TeacherId();
        return await db.Teachers.AnyAsync(t => t.Id == id && t.IsAdmin, ct);
    }
}
