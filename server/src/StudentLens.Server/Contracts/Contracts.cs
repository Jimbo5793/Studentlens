using System.Text.RegularExpressions;

namespace StudentLens.Server.Contracts;

// Request and response bodies (JSON, camelCase).

public record LoginRequest(string? Username, string? Password);
public record TeacherDto(string Username, string DisplayName, bool IsAdmin);
public record LoginResponse(string Token, DateTime ExpiresAt, TeacherDto Teacher);

public record CreateTeacherRequest(string? Username, string? DisplayName, string? Password, bool IsAdmin);

public record GroupDto(string Code, int StudentCount, DateTime UpdatedAt);

public record TemplateDto(string? Pose, string? Model, float[]? Embedding);

public record StudentDto(
    Guid Id, string Name, string Group, int? Year, bool IsStaff, string Source, List<TemplateDto> Templates);

public record CreateStudentRequest(
    Guid? Id, string? Name, string? Group, int? Year, bool IsStaff, string? Source, List<TemplateDto>? Templates);

/// <summary>What a phone downloads: the students of the requested groups, and when, to compare with GroupDto.UpdatedAt later.</summary>
public record DownloadResponse(List<StudentDto> Students, List<GroupDto> Groups, DateTime DownloadedAt);

/// <summary>
/// The rules for enrolled people. The app checks the same rules (StudentDetails
/// in the app's core module), so a valid enrolment is never refused here.
/// </summary>
public static partial class Rules
{
    public const int MinYear = 1;
    public const int MaxYear = 5;
    public const int MaxNameLength = 100;
    public const int MaxTemplates = 20;
    public const int MinPasswordLength = 10;
    /// <summary>MobileFaceNet templates have 128 numbers.</summary>
    public const int EmbeddingSize = 128;
    public static readonly string[] Sources = ["GALLERY_PHOTO", "CAMERA_PHOTO", "MULTI_CAPTURE"];

    [GeneratedRegex(@"^[A-Za-z0-9()\-]{1,32}$")]
    private static partial Regex GroupPattern();

    public static bool IsValidGroup(string? code) => code is not null && GroupPattern().IsMatch(code);

    [GeneratedRegex(@"^[a-z0-9._-]{3,64}$")]
    private static partial Regex UsernamePattern();

    public static bool IsValidUsername(string? username) => username is not null && UsernamePattern().IsMatch(username);

    /// <summary>Errors per field (empty when valid). Group codes and names are expected trimmed.</summary>
    public static Dictionary<string, string[]> Check(CreateStudentRequest r)
    {
        var errors = new Dictionary<string, string[]>();
        if (r.Id is null || r.Id == Guid.Empty) errors["id"] = ["Required."];
        if (string.IsNullOrWhiteSpace(r.Name)) errors["name"] = ["Required."];
        else if (r.Name.Length > MaxNameLength) errors["name"] = [$"At most {MaxNameLength} characters."];
        if (!IsValidGroup(r.Group)) errors["group"] = ["Use 1–32 letters, digits, hyphens and brackets, e.g. 9723005-1 or 9723005(a)."];
        if (r.IsStaff && r.Year is not null) errors["year"] = ["Staff have no year."];
        if (!r.IsStaff && r.Year is not (>= MinYear and <= MaxYear)) errors["year"] = [$"Enter a year from {MinYear} to {MaxYear}."];
        if (r.Source is null || !Sources.Contains(r.Source)) errors["source"] = [$"One of {string.Join(", ", Sources)}."];

        var templates = r.Templates ?? [];
        if (templates.Count is 0 or > MaxTemplates) errors["templates"] = [$"Send 1 to {MaxTemplates} templates."];
        for (var i = 0; i < templates.Count; i++)
        {
            var problem = CheckTemplate(templates[i]);
            if (problem is not null) errors[$"templates[{i}]"] = [problem];
        }
        return errors;
    }

    private static string? CheckTemplate(TemplateDto t)
    {
        if (string.IsNullOrWhiteSpace(t.Pose) || t.Pose.Length > 32) return "Pose is required (at most 32 characters).";
        // Learned templates stay on the phone that learned them
        if (t.Pose == "LEARNED") return "Learned templates are not uploaded.";
        if (string.IsNullOrWhiteSpace(t.Model) || t.Model.Length > 64) return "Model is required (at most 64 characters).";
        if (t.Embedding is null || t.Embedding.Length != EmbeddingSize) return $"Embedding must have {EmbeddingSize} numbers.";
        if (t.Embedding.Any(x => !float.IsFinite(x))) return "Embedding must contain only numbers.";
        // The app normalises every template to length 1; anything else is not a real template
        var length = Math.Sqrt(t.Embedding.Sum(x => (double)x * x));
        if (Math.Abs(length - 1) > 0.01) return "Embedding must be normalised (length 1).";
        return null;
    }
}
