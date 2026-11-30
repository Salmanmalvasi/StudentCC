import argparse

import uvicorn

from .app import create_app
from .config import Settings


def main() -> None:
    parser = argparse.ArgumentParser(description="Run StudentCC's local class-statistics server")
    parser.add_argument("--host", help="Defaults to 127.0.0.1; development refuses external bindings")
    parser.add_argument("--port", type=int, help="Defaults to 8766")
    parser.add_argument("--db", help="SQLite database path; defaults outside the repository")
    parser.add_argument("--dev", action="store_true", help="Explicitly enable local UUID authentication on loopback only")
    arguments = parser.parse_args()
    try:
        settings = Settings.from_environment(host=arguments.host, port=arguments.port, database_path=arguments.db,
                                             auth_mode="development" if arguments.dev else None)
        app = create_app(settings)
    except ValueError as error:
        parser.error(str(error))
    uvicorn.run(app, host=settings.bind_host, port=settings.port, proxy_headers=False, access_log=False)


if __name__ == "__main__":
    main()
