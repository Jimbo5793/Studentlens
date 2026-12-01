namespace StudentLens.Server.Data;

/// <summary>A person who can log in to the app. Accounts are created by an admin; there is no sign-up.</summary>
public class Teacher
{
    public int Id { get; set; }
    public string Username { get; set; } = "";
    public string DisplayName { get; set; } = "";
    public string PasswordHash { get; set; } = "";
    public bool IsAdmin { get; set; }
    public DateTime CreatedAt { get; set; }
}

/// <summary>
/// One issued login token. A token is only accepted while its row exists, so
/// logging out (deleting the row) cancels it at once, before it expires.
/// </summary>
public class AuthToken
{
    public int Id { get; set; }
    public int TeacherId { get; set; }
    public Guid Jti { get; set; }
    public DateTime CreatedAt { get; set; }
    public DateTime ExpiresAt { get; set; }

    public Teacher? Teacher { get; set; }
}

/// <summary>A student group, e.g. "9725003" or "9723005-1". Created when its first student is enrolled.</summary>
public class Group
{
    public int Id { get; set; }
    public string Code { get; set; } = "";
    public DateTime CreatedAt { get; set; }
    /// <summary>Last time a student was added to or removed from the group, so phones can tell their copy is old.</summary>
    public DateTime UpdatedAt { get; set; }

    public List<Student> Students { get; set; } = [];
}

/// <summary>
/// An enrolled person: a student, or a staff member (who has no year).
/// The id is made by the phone that enrolled them, so it is the same everywhere.
/// </summary>
public class Student
{
    public Guid Id { get; set; }
    public int GroupId { get; set; }
    public string Name { get; set; } = "";
    public int? Year { get; set; }
    public bool IsStaff { get; set; }
    /// <summary>How they were enrolled: GALLERY_PHOTO, CAMERA_PHOTO or MULTI_CAPTURE.</summary>
    public string Source { get; set; } = "";
    public int CreatedByTeacherId { get; set; }
    public DateTime CreatedAt { get; set; }

    public Group? Group { get; set; }
    public List<FaceTemplate> Templates { get; set; } = [];
}

/// <summary>
/// One face template: the numbers the face model produced – never an image.
/// [Model] names the model that made it; templates from different models
/// cannot be compared, so a phone must ignore templates of a model it doesn't run.
/// </summary>
public class FaceTemplate
{
    public int Id { get; set; }
    public Guid StudentId { get; set; }
    public string Pose { get; set; } = "";
    public string Model { get; set; } = "";
    public float[] Embedding { get; set; } = [];
    public DateTime CreatedAt { get; set; }
}

/// <summary>Who downloaded which students to their phone, and when – face templates are sensitive data.</summary>
public class DownloadLogEntry
{
    public int Id { get; set; }
    public int TeacherId { get; set; }
    /// <summary>"all", or the downloaded group codes separated by commas.</summary>
    public string Scope { get; set; } = "";
    public int StudentCount { get; set; }
    public DateTime At { get; set; }
}
