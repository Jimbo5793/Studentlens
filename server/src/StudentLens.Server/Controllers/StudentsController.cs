using Regex = System.Text.RegularExpressions.Regex;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.EntityFrameworkCore;
using StudentLens.Server.Auth;
using StudentLens.Server.Contracts;
using StudentLens.Server.Data;

namespace StudentLens.Server.Controllers;

[ApiController]
[Authorize]
public class StudentsController(AppDbContext db) : ControllerBase
{
    /// <summary>Every group with how many people are enrolled in it.</summary>
    [HttpGet("groups")]
    public async Task<List<GroupDto>> Groups(CancellationToken ct) =>
        await db.Groups.OrderBy(g => g.Code)
            .Select(g => new GroupDto(g.Code, g.Students.Count, g.UpdatedAt))
            .ToListAsync(ct);

    /// <summary>
    /// Downloads people with their templates, for recognition without a connection:
    /// <c>?group=9725003&amp;group=9723005-1</c> for some groups, or <c>?all=true</c> for everyone.
    /// Every download is recorded (who, what, when). 404 when a group doesn't exist.
    /// </summary>
    [HttpGet("students")]
    public async Task<ActionResult<DownloadResponse>> Download(
        [FromQuery(Name = "group")] string[] groups, [FromQuery] bool all, CancellationToken ct)
    {
        if (!all && groups.Length == 0)
            return ValidationProblem(new ValidationProblemDetails(
                new Dictionary<string, string[]> { ["group"] = ["Name at least one group, or use all=true."] }));

        var codes = groups.Select(g => g.Trim()).Distinct().ToList();
        var groupQuery = all ? db.Groups : db.Groups.Where(g => codes.Contains(g.Code));
        var found = await groupQuery.OrderBy(g => g.Code)
            .Select(g => new GroupDto(g.Code, g.Students.Count, g.UpdatedAt)).ToListAsync(ct);
        var missing = all ? [] : codes.Except(found.Select(g => g.Code)).ToList();
        if (missing.Count > 0)
            return NotFound(new ProblemDetails { Title = $"No such group: {string.Join(", ", missing)}" });

        var foundCodes = found.Select(g => g.Code).ToList();
        var students = await db.Students.AsNoTracking()
            .Where(s => foundCodes.Contains(s.Group!.Code))
            .OrderBy(s => s.Name)
            .Select(s => new StudentDto(s.Id, s.Name, s.Group!.Code, s.Year, s.IsStaff, s.Source,
                s.Templates.OrderBy(t => t.Id).Select(t => new TemplateDto(t.Pose, t.Model, t.Embedding)).ToList()))
            .ToListAsync(ct);

        var now = DateTime.UtcNow;
        db.DownloadLog.Add(new DownloadLogEntry
        {
            TeacherId = User.TeacherId(),
            Scope = all ? "all" : string.Join(",", foundCodes),
            StudentCount = students.Count,
            At = now,
        });
        await db.SaveChangesAsync(ct);
        return new DownloadResponse(students, found, now);
    }

    /// <summary>
    /// Enrols a person. The group is created if it is new.
    /// 201 with the person, 400 naming each wrong field, 409 when the same name is already in that group
    /// or the id is already used.
    /// </summary>
    [HttpPost("students")]
    public async Task<ActionResult<StudentDto>> Create(CreateStudentRequest request, CancellationToken ct)
    {
        var r = request with { Name = CollapseSpaces(request.Name), Group = request.Group?.Trim() };
        var errors = Rules.Check(r);
        if (errors.Count > 0) return ValidationProblem(new ValidationProblemDetails(errors));

        if (await db.Students.AnyAsync(s => s.Id == r.Id, ct))
            return Conflict(new ProblemDetails { Title = "A person with this id is already enrolled." });

        var now = DateTime.UtcNow;
        var group = await db.Groups.FirstOrDefaultAsync(g => g.Code == r.Group, ct);
        if (group is null)
        {
            group = new Group { Code = r.Group!, UpdatedAt = now };
            db.Groups.Add(group);
        }
        else
        {
            var wanted = r.Name!.ToLowerInvariant();
            var names = await db.Students.Where(s => s.GroupId == group.Id).Select(s => s.Name).ToListAsync(ct);
            if (names.Any(n => n.ToLowerInvariant() == wanted))
                return Conflict(new ProblemDetails { Title = $"{r.Name} is already enrolled in group {group.Code}." });
            group.UpdatedAt = now;
        }

        var student = new Student
        {
            Id = r.Id!.Value,
            Group = group,
            Name = r.Name!,
            Year = r.Year,
            IsStaff = r.IsStaff,
            Source = r.Source!,
            CreatedByTeacherId = User.TeacherId(),
            Templates = r.Templates!.Select(t => new FaceTemplate { Pose = t.Pose!, Model = t.Model!, Embedding = t.Embedding! }).ToList(),
        };
        db.Students.Add(student);
        await db.SaveChangesAsync(ct);

        var dto = new StudentDto(student.Id, student.Name, group.Code, student.Year, student.IsStaff, student.Source,
            student.Templates.Select(t => new TemplateDto(t.Pose, t.Model, t.Embedding)).ToList());
        return StatusCode(StatusCodes.Status201Created, dto);
    }

    /// <summary>204 when deleted, 404 when not found, 403 unless you enrolled them or are an admin.</summary>
    [HttpDelete("students/{id:guid}")]
    public async Task<IActionResult> Delete(Guid id, CancellationToken ct)
    {
        var student = await db.Students.Include(s => s.Group).FirstOrDefaultAsync(s => s.Id == id, ct);
        if (student is null) return NotFound();

        var teacherId = User.TeacherId();
        var isAdmin = await db.Teachers.AnyAsync(t => t.Id == teacherId && t.IsAdmin, ct);
        if (student.CreatedByTeacherId != teacherId && !isAdmin) return Forbid();

        student.Group!.UpdatedAt = DateTime.UtcNow;
        db.Students.Remove(student);
        await db.SaveChangesAsync(ct);
        return NoContent();
    }

    private static string? CollapseSpaces(string? name) => name is null ? null : Regex.Replace(name.Trim(), @"\s+", " ");
}
