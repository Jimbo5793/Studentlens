FROM mcr.microsoft.com/dotnet/sdk:10.0 AS build
WORKDIR /src
COPY global.json ./
COPY src/StudentLens.Server/StudentLens.Server.csproj src/StudentLens.Server/
RUN dotnet restore src/StudentLens.Server/StudentLens.Server.csproj
COPY src/ src/
RUN dotnet publish src/StudentLens.Server/StudentLens.Server.csproj -c Release -o /app/publish --no-restore

FROM mcr.microsoft.com/dotnet/aspnet:10.0
WORKDIR /app
COPY --from=build /app/publish .
USER app
ENTRYPOINT ["dotnet", "StudentLens.Server.dll"]
